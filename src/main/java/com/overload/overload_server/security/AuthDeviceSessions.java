package com.overload.overload_server.security;

import com.overload.overload_server.account.InternalTestAccount;
import com.overload.overload_server.account.PublicDemoAccount;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;
import org.springframework.core.serializer.support.DeserializingConverter;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.UUID;

@Service
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
public class AuthDeviceSessions {
	private static final Duration ACTIVITY_INTERVAL = Duration.ofMinutes(1);
	private final JdbcTemplate jdbc;
	private final SessionPolicy policy;
	private final TransactionTemplate transaction;
	private final boolean production;
	private final DeserializingConverter deserializer = new DeserializingConverter();

	AuthDeviceSessions(JdbcTemplate jdbc, SessionPolicy policy, PlatformTransactionManager manager, Environment environment) {
		this.jdbc = jdbc;
		this.policy = policy;
		this.transaction = new TransactionTemplate(manager);
		this.production = environment.acceptsProfiles(Profiles.of("production", "prod"));
	}

	public void lockAccount(UUID userId) {
		if (!TransactionSynchronizationManager.isActualTransactionActive()) {
			throw new IllegalStateException("Device membership requires a transaction");
		}
		if (jdbc.queryForList("SELECT id FROM users WHERE id = ? FOR UPDATE", UUID.class, userId).isEmpty()) {
			throw new SessionReauthentication.SessionChanged();
		}
	}

	void register(String sessionId, SessionMetadata metadata, UUID deviceId, String userAgent) {
        register(sessionId, metadata, deviceId, userAgent, false);
    }

    void register(String sessionId, SessionMetadata metadata, UUID deviceId, String userAgent, boolean adminScope) {
		var agent = DeviceAgent.from(userAgent);
		int saved = jdbc.update("""
				INSERT INTO auth_device_sessions (id, user_id, device_id, spring_session_primary_id,
					login_started_at, last_authenticated_at, os, browser, device_type, admin_scope)
				SELECT ?, ?, ?, primary_id, ?, ?, ?, ?, ?, ? FROM spring_session
				WHERE session_id = ? AND principal_name = ? AND expiry_time > ?
				""", UUID.randomUUID(), metadata.userId(), deviceId, Timestamp.from(metadata.loginStartedAt()),
				Timestamp.from(metadata.loginStartedAt()), agent.os(), agent.browser(), agent.type(), adminScope,
				sessionId, metadata.userId().toString(), System.currentTimeMillis());
		if (saved != 1) {
			throw new SessionReauthentication.SessionChanged();
		}
	}

    public void validateLogin(UUID userId, boolean adminScope) {
        if (production && InternalTestAccount.is(userId)) throw new SessionReauthentication.SessionChanged();
        if (!Boolean.TRUE.equals(jdbc.queryForObject("""
            SELECT EXISTS (SELECT 1 FROM users WHERE id=? AND NOT suspended AND NOT recovery_auth_locked
                AND (NOT ? OR admin_role IN ('ADMIN','SUPER_ADMIN')))
            """, Boolean.class, userId, adminScope))) throw new SessionReauthentication.SessionChanged();
    }

    enum Access { DENIED, OTHER_SCOPE, ALLOWED }

    /** Checks the login of every signed-in request. A member's activity time only needs minutes, so most
     * requests write nothing. An administrator login ends 30 minutes after its last request, so each one is stored. */
    Access access(String sessionId, UUID userId, boolean adminScope) {
		if (production && InternalTestAccount.is(userId)) return Access.DENIED;
		if (PublicDemoAccount.is(userId)) {
			return demoWindow(sessionId) == null ? Access.DENIED : adminScope ? Access.OTHER_SCOPE : Access.ALLOWED;
		}
		var now = policy.now().truncatedTo(ChronoUnit.MICROS);
		return jdbc.queryForList("""
				WITH current_membership AS (
					SELECT d.id, d.admin_scope FROM auth_device_sessions d JOIN spring_session s ON s.primary_id = d.spring_session_primary_id
					WHERE s.session_id = ? AND d.user_id = ? AND s.principal_name = ? AND s.expiry_time > ?
					AND (NOT d.admin_scope OR d.login_started_at > ? AND d.last_authenticated_at > ?)
                    AND EXISTS (SELECT 1 FROM users u WHERE u.id=d.user_id AND NOT u.suspended AND NOT u.recovery_auth_locked)
				), activity AS (
					UPDATE auth_device_sessions SET last_authenticated_at = ?
					WHERE id IN (SELECT id FROM current_membership) AND (admin_scope OR last_authenticated_at <= ?)
				)
				SELECT admin_scope FROM current_membership
				""", Boolean.class, sessionId, userId, userId.toString(), System.currentTimeMillis(),
				Timestamp.from(now.minus(SessionPolicy.ADMIN_LIFETIME)), Timestamp.from(now.minus(SessionPolicy.ADMIN_IDLE_TIMEOUT)),
				Timestamp.from(now), Timestamp.from(now.minus(ACTIVITY_INTERVAL))).stream().findFirst()
				.map(scope -> scope == adminScope ? Access.ALLOWED : Access.OTHER_SCOPE).orElse(Access.DENIED);
	}

    // A CSRF-protected, device-bound activity request or a confirmed workout finish advances the DEMO idle deadline.
    // While this login edits an ACTIVE workout, only the absolute deadline applies.
    // Regular authentication reads never write the DEMO activity timestamp.
    record DemoWindow(UUID deviceId, Instant checkedAt, Instant idleExpiresAt, Instant absoluteExpiresAt) { }

    DemoWindow demoWindow(String sessionId) {
        var now = policy.now();
        return jdbc.query("""
                SELECT d.device_id, d.login_started_at, d.last_authenticated_at,
                    EXISTS (SELECT 1 FROM workout_sessions w
                        WHERE w.user_id=d.user_id AND w.editor_device_id=d.device_id AND w.status='ACTIVE') AS working_out
                FROM auth_device_sessions d JOIN spring_session s ON s.primary_id=d.spring_session_primary_id
                JOIN users u ON u.id=d.user_id
                WHERE s.session_id=? AND d.user_id=? AND s.principal_name=? AND s.expiry_time>?
                    AND NOT u.suspended AND NOT u.recovery_auth_locked AND NOT d.admin_scope
                """, (row, index) -> {
            var started = row.getTimestamp("login_started_at").toInstant();
            var absolute = started.plus(PublicDemoAccount.LOGIN_LIFETIME);
            var idle = row.getBoolean("working_out") ? absolute
                    : row.getTimestamp("last_authenticated_at").toInstant().plus(PublicDemoAccount.IDLE_TIMEOUT);
            if (started.isAfter(now) || !now.isBefore(idle) || !now.isBefore(absolute)) return null;
            return new DemoWindow(row.getObject("device_id", UUID.class), now, idle, absolute);
        }, sessionId, PublicDemoAccount.ID, PublicDemoAccount.ID.toString(), System.currentTimeMillis())
                .stream().filter(java.util.Objects::nonNull).findFirst().orElse(null);
    }

    DemoWindow demoActivity(String sessionId, UUID device) {
        var window = demoWindow(sessionId);
        if (window != null && window.deviceId().equals(device)) {
            var now = window.checkedAt().truncatedTo(ChronoUnit.MICROS);
            jdbc.update("""
                    UPDATE auth_device_sessions d SET last_authenticated_at=? FROM spring_session s
                    WHERE d.spring_session_primary_id=s.primary_id AND s.session_id=?
                        AND d.user_id=? AND d.device_id=? AND d.last_authenticated_at<=?
                    """, Timestamp.from(now), sessionId, PublicDemoAccount.ID, device, Timestamp.from(now.minusSeconds(10)));
            window = demoWindow(sessionId);
        }
        if (window == null || !window.deviceId().equals(device)) throw new SessionReauthentication.SessionChanged();
        return window;
    }

	public boolean hasMembership(String sessionId, UUID userId) {
		if (production && InternalTestAccount.is(userId)) return false;
		if (PublicDemoAccount.is(userId)) return demoWindow(sessionId) != null;
		return Boolean.TRUE.equals(jdbc.queryForObject("""
				SELECT EXISTS (SELECT FROM auth_device_sessions d JOIN spring_session s ON s.primary_id = d.spring_session_primary_id
					WHERE s.session_id = ? AND d.user_id = ? AND s.principal_name = ? AND s.expiry_time > ?
                    AND EXISTS (SELECT 1 FROM users u WHERE u.id=d.user_id AND NOT u.suspended AND NOT u.recovery_auth_locked))
				""", Boolean.class, sessionId, userId, userId.toString(), System.currentTimeMillis()));
	}

	void move(String previousPrimary, String newPrimary, UUID userId) {
		if (jdbc.update("""
				UPDATE auth_device_sessions SET spring_session_primary_id = ?
				WHERE spring_session_primary_id = ? AND user_id = ?
				""", newPrimary, previousPrimary, userId) != 1) {
			throw new SessionReauthentication.SessionChanged();
		}
	}

	public UUID currentDevice(UUID userId, String sessionId) {
		return jdbc.query("""
				SELECT d.device_id FROM auth_device_sessions d JOIN spring_session s ON s.primary_id=d.spring_session_primary_id
				WHERE s.session_id=? AND d.user_id=? AND s.principal_name=? AND s.expiry_time>?
				""", (row, index) -> row.getObject(1, UUID.class),
				sessionId, userId, userId.toString(), System.currentTimeMillis()).stream().findFirst().orElse(null);
	}

	DeviceList list(UUID userId, String sessionId) {
		var rows = liveSessions(userId);
		var current = current(rows, sessionId);
		var grouped = new LinkedHashMap<UUID, Device>();
		for (var row : rows) {
			var first = grouped.get(row.deviceId());
			var started = first != null && first.loginStartedAt().isBefore(row.started()) ? first.loginStartedAt() : row.started();
			grouped.put(row.deviceId(), first == null
					? new Device(row.deviceId(), row.deviceId().equals(current.deviceId()), "SIGNED_IN",
						row.os(), row.browser(), row.type(), row.environment(), started, row.activity())
					: new Device(first.deviceId(), first.current(), first.status(), first.os(), first.browser(),
						first.deviceType(), first.executionEnvironment() != null ? first.executionEnvironment() : row.environment(),
						started, first.lastAuthenticatedAt()));
		}
		var devices = new ArrayList<Device>();
		devices.add(grouped.remove(current.deviceId()));
		devices.addAll(grouped.values());
		return new DeviceList(userId, current.deviceId(), devices);
	}

	void observeEnvironment(UUID userId, String sessionId, ExecutionEnvironment environment) {
		transaction.executeWithoutResult(status -> {
			lockAccount(userId);
			var deviceId = jdbc.queryForList("""
					SELECT d.device_id FROM auth_device_sessions d JOIN spring_session s ON s.primary_id = d.spring_session_primary_id
					WHERE s.session_id = ? AND d.user_id = ? AND s.principal_name = ? AND s.expiry_time > ?
                    AND EXISTS (SELECT 1 FROM users u WHERE u.id=d.user_id AND NOT u.suspended AND NOT u.recovery_auth_locked)
					""", UUID.class, sessionId, userId, userId.toString(), System.currentTimeMillis())
					.stream().findFirst().orElseThrow(SessionReauthentication.SessionChanged::new);
			jdbc.update("""
					UPDATE auth_device_sessions SET execution_environment = ?
					WHERE user_id = ? AND device_id = ? AND execution_environment IS DISTINCT FROM ?
					""", environment.name(), userId, deviceId, environment.name());
		});
	}

	Revocation revoke(UUID userId, String sessionId, Logout body) {
		return transaction.execute(status -> {
			lockAccount(userId);
			var rows = liveSessions(userId);
			var current = current(rows, sessionId);
			var targets = rows.stream().filter(row -> switch (body.scope()) {
				case DEVICE -> row.deviceId().equals(body.deviceId());
				case OTHERS -> !row.deviceId().equals(current.deviceId());
				case ALL -> true;
			}).toList();
			if (targets.isEmpty()) return new Revocation(userId, 0, 0, false);
			// The account lock protects the selection from login/rotation. A concurrent expiry cleanup may win deletion.
			var deleted = jdbc.queryForList("""
					DELETE FROM spring_session WHERE session_id = ANY (?)
					RETURNING session_id
					""", String.class, (Object) targets.stream().map(Membership::sessionId).toArray(String[]::new));
			var affected = targets.stream().filter(row -> deleted.contains(row.sessionId())).map(Membership::deviceId).distinct().count();
			return new Revocation(userId, affected, deleted.size(), deleted.contains(sessionId));
		});
	}

	void revokeCurrent(UUID userId, String sessionId) {
		transaction.executeWithoutResult(status -> {
			lockAccount(userId);
			jdbc.update("""
					DELETE FROM spring_session s USING auth_device_sessions d
					WHERE d.spring_session_primary_id = s.primary_id AND d.user_id = ? AND s.session_id = ?
					""", userId, sessionId);
		});
	}

	private List<Membership> liveSessions(UUID userId) {
		return jdbc.query("""
				SELECT s.session_id, d.device_id, d.os, d.browser, d.device_type, d.execution_environment, d.last_authenticated_at,
					m.attribute_bytes AS metadata, c.attribute_bytes AS security_context
				FROM auth_device_sessions d
				JOIN spring_session s ON s.primary_id = d.spring_session_primary_id
				JOIN spring_session_attributes m ON m.session_primary_id = s.primary_id AND m.attribute_name = ?
				JOIN spring_session_attributes c ON c.session_primary_id = s.primary_id AND c.attribute_name = ?
				WHERE d.user_id = ? AND s.principal_name = ? AND s.expiry_time > ?
                    AND EXISTS (SELECT 1 FROM users u WHERE u.id=d.user_id AND NOT u.suspended AND NOT u.recovery_auth_locked)
				ORDER BY d.last_authenticated_at DESC, d.device_id, d.id
				""", (row, index) -> {
			if (!(deserializer.convert(row.getBytes("metadata")) instanceof SessionMetadata metadata)
					|| !userId.equals(metadata.userId()) || !policy.isActive(metadata)
					|| !(deserializer.convert(row.getBytes("security_context")) instanceof SecurityContext context)
					|| context.getAuthentication() == null || !context.getAuthentication().isAuthenticated()
					|| !(context.getAuthentication().getPrincipal() instanceof SessionPrincipal principal)
					|| !userId.equals(principal.userId())) {
				return null;
			}
			return new Membership(row.getString("session_id"), row.getObject("device_id", UUID.class),
					row.getString("os"), row.getString("browser"), row.getString("device_type"),
					row.getString("execution_environment"), metadata.loginStartedAt(), row.getTimestamp("last_authenticated_at").toInstant());
		}, SessionMetadata.ATTRIBUTE, HttpSessionSecurityContextRepository.SPRING_SECURITY_CONTEXT_KEY,
				userId, userId.toString(), System.currentTimeMillis()).stream().filter(java.util.Objects::nonNull).toList();
	}

	private static Membership current(List<Membership> rows, String sessionId) {
		return rows.stream().filter(row -> row.sessionId().equals(sessionId)).findFirst()
				.orElseThrow(SessionReauthentication.SessionChanged::new);
	}

	enum Scope { DEVICE, OTHERS, ALL }
	enum ExecutionEnvironment { BROWSER, STANDALONE }
	record EnvironmentObservation(String executionEnvironment) {
		@com.fasterxml.jackson.annotation.JsonAnySetter
		public void unexpected(String field, Object value) { throw new IllegalArgumentException("Unexpected field"); }
	}
	record Logout(Scope scope, UUID deviceId) { }
	record Revocation(UUID userId, long revokedDeviceCount, int revokedSessionCount, boolean currentSessionRevoked) { }
	record DeviceList(UUID userId, UUID currentDeviceId, List<Device> devices) { }
	record Device(UUID deviceId, boolean current, String status, String os, String browser, String deviceType, String executionEnvironment,
			Instant loginStartedAt, Instant lastAuthenticatedAt) { }
	private record Membership(String sessionId, UUID deviceId, String os, String browser, String type, String environment, Instant started,
			Instant activity) { }

}
