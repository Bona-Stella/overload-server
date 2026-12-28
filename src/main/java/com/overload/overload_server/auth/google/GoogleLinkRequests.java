package com.overload.overload_server.auth.google;

import com.overload.overload_server.account.VerifiedIdentity;
import com.overload.overload_server.auth.identity.GoogleIdentityService;
import com.overload.overload_server.security.EmailOwnershipProof;
import com.overload.overload_server.security.ReauthenticationSessionRepository;
import com.overload.overload_server.security.SessionPolicy;
import com.overload.overload_server.security.SessionReauthentication;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.core.serializer.support.DeserializingConverter;
import org.springframework.core.serializer.support.SerializingConverter;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.oauth2.client.web.AuthorizationRequestRepository;
import org.springframework.security.oauth2.core.OAuth2AuthenticationException;
import org.springframework.security.oauth2.core.OAuth2Error;
import org.springframework.security.oauth2.core.endpoint.OAuth2AuthorizationRequest;
import org.springframework.security.oauth2.core.oidc.user.OidcUser;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.io.Serializable;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Duration;
import java.time.Instant;

/** Keeps the single pending link request of a signed-in browser session and consumes it exactly once. */
@Component
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
@ConditionalOnProperty(name = "GOOGLE_OIDC_ENABLED", havingValue = "true")
final class GoogleLinkRequests implements AuthorizationRequestRepository<OAuth2AuthorizationRequest> {
	static final String ATTRIBUTE = GoogleLinkRequests.class.getName() + ".pending";
	static final Duration REQUEST_TTL = Duration.ofMinutes(5);
	private static final String CLAIMED = ATTRIBUTE + ".claimed";
	private static final String STARTED = ATTRIBUTE + ".started";
	private final JdbcTemplate jdbc;
	private final TransactionTemplate transaction;
	private final SessionReauthentication sessions;
	private final SessionPolicy policy;
	private final GoogleIdentityService changes;

	GoogleLinkRequests(JdbcTemplate jdbc, PlatformTransactionManager manager, SessionReauthentication sessions,
			SessionPolicy policy, GoogleIdentityService changes) {
		this.jdbc = jdbc;
		this.transaction = new TransactionTemplate(manager);
		this.sessions = sessions;
		this.policy = policy;
		this.changes = changes;
	}

	void begin(HttpServletRequest request, SessionReauthentication.Snapshot snapshot) {
		transaction.executeWithoutResult(status -> {
			var verified = changes.authorizeLink(snapshot, null, null);
			request.setAttribute(STARTED, new Pending(snapshot, policy.now(), null, verified.proof(), changes.version(snapshot.userId())));
		});
	}

	void verified(HttpServletRequest request, OidcUser user) {
		if (!(request.getAttribute(CLAIMED) instanceof Pending pending)) { throw new SessionReauthentication.SessionChanged(); }
		var identity = VerifiedIdentity.google(user.getIdToken().getIssuer().toString(), user.getIdToken().getSubject());
		changes.link(pending.snapshot(), pending.emailProof(), pending.identityVersion(), identity, () -> requireUnexpired(pending));
	}

	@Override public OAuth2AuthorizationRequest loadAuthorizationRequest(HttpServletRequest request) {
		var session = request.getSession(false);
		if (session == null) { return null; }
		var pending = read(session.getId());
		return pending != null && matches(pending, request.getParameter("state")) ? pending.authorization() : null;
	}

	@Override public void saveAuthorizationRequest(OAuth2AuthorizationRequest authorization, HttpServletRequest request, HttpServletResponse response) {
		try { save(authorization, request); }
		catch (RuntimeException failure) {
			// The redirect filter can log this exception. Never attach JDBC values or provider/session details.
			throw new OAuth2AuthenticationException(new OAuth2Error("google_link_unavailable"));
		}
	}

	private void save(OAuth2AuthorizationRequest authorization, HttpServletRequest request) {
		if (authorization == null) { return; }
		if (!(request.getAttribute(STARTED) instanceof Pending started)) { throw new SessionReauthentication.SessionChanged(); }
		var pending = new Pending(started.snapshot(), started.startedAt(), authorization, started.emailProof(), started.identityVersion());
		transaction.executeWithoutResult(status -> {
			sessions.lockAccount(pending.snapshot().userId());
			validate(pending); sessions.validate(pending.snapshot());
			jdbc.update("""
					INSERT INTO spring_session_attributes (session_primary_id, attribute_name, attribute_bytes)
					SELECT primary_id, ?, ? FROM spring_session WHERE session_id = ?
					ON CONFLICT (session_primary_id, attribute_name) DO UPDATE SET attribute_bytes = EXCLUDED.attribute_bytes
					""", ATTRIBUTE, new SerializingConverter().convert(pending), pending.snapshot().sessionId());
			var stored = read(pending.snapshot().sessionId());
			if (stored == null || !matches(stored, authorization.getState()) || !stored.snapshot().equals(pending.snapshot())) {
				throw new SessionReauthentication.SessionChanged();
			}
		});
	}

	@Override public OAuth2AuthorizationRequest removeAuthorizationRequest(HttpServletRequest request, HttpServletResponse response) {
		var snapshot = (SessionReauthentication.Snapshot) request.getAttribute(GoogleLinkSecurity.SNAPSHOT);
		if (snapshot == null) { return null; }
		var pending = transaction.execute(status -> {
			// Use account, identity and session lock order, matching email reauthentication.
			var hint = read(snapshot.sessionId());
			if (hint == null || !matches(hint, request.getParameter("state")) || !hint.snapshot().equals(snapshot)) { return null; }
			sessions.lockAccount(snapshot.userId());
			validate(hint); sessions.validate(snapshot);
			var current = read(snapshot.sessionId());
			if (current == null || !matches(current, request.getParameter("state")) || !current.snapshot().equals(snapshot)) { return null; }
			int consumed = jdbc.update("""
					DELETE FROM spring_session_attributes WHERE attribute_name = ?
					AND session_primary_id = (SELECT primary_id FROM spring_session WHERE session_id = ?)
					""", ATTRIBUTE, snapshot.sessionId());
			if (consumed != 1 || read(snapshot.sessionId()) != null) { throw new SessionReauthentication.SessionChanged(); }
			return current;
		});
		if (pending == null) { return null; }
		request.setAttribute(CLAIMED, pending);
		// Consumption is committed before any provider network exchange; even expiry/cancellation cannot replay it.
		requireUnexpired(pending);
		return pending.authorization();
	}

	private void validate(Pending pending) {
		changes.authorizeLink(pending.snapshot(), pending.emailProof(), pending.identityVersion());
		requireUnexpired(pending);
		TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
			@Override public void beforeCommit(boolean readOnly) { requireUnexpired(pending); }
		});
	}

	private void requireUnexpired(Pending pending) {
		if (policy.now().isBefore(pending.startedAt()) || pending.expired(policy.now())) { throw new SessionReauthentication.SessionChanged(); }
	}

	private Pending read(String sessionId) {
		var values = jdbc.queryForList("""
				SELECT a.attribute_bytes FROM spring_session_attributes a JOIN spring_session s ON s.primary_id=a.session_primary_id
				WHERE s.session_id=? AND a.attribute_name=?
				""", byte[].class, sessionId, ATTRIBUTE);
		return !values.isEmpty() && new DeserializingConverter().convert(values.getFirst()) instanceof Pending pending ? pending : null;
	}

	private static boolean matches(Pending pending, String state) {
		return pending.authorization() != null && state != null && MessageDigest.isEqual(
				pending.authorization().getState().getBytes(StandardCharsets.UTF_8), state.getBytes(StandardCharsets.UTF_8));
	}

	record Pending(SessionReauthentication.Snapshot snapshot, Instant startedAt, OAuth2AuthorizationRequest authorization,
			EmailOwnershipProof emailProof, long identityVersion) implements Serializable {
		Pending {
			if (emailProof == null) { throw new ReauthenticationSessionRepository.EmailProofRequired(); }
		}
		boolean expired(Instant now) { return !now.isBefore(startedAt.plus(REQUEST_TTL)); }
		@Override public String toString() { return "GoogleLinkPending[redacted]"; }
	}
}
