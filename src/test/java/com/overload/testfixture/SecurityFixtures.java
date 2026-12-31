package com.overload.testfixture;

import com.overload.overload_server.security.VerifiedSessionLogin;
import com.overload.overload_server.security.AuthDeviceSessions;
import com.overload.overload_server.security.SessionReauthentication;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.bind.annotation.RequestParam;
import com.overload.overload_server.security.SecurityConfiguration;
import com.overload.overload_server.security.SessionMetadata;
import com.overload.overload_server.security.SessionPolicy;
import com.overload.overload_server.security.SessionPrincipal;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.core.annotation.Order;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;
import org.springframework.security.web.csrf.HttpSessionCsrfTokenRepository;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;

/** Explicitly imported only in tests, outside the application's component-scan package. */
@TestConfiguration(proxyBeanMethods = false)
@Import(SecurityFixtures.Login.class)
public class SecurityFixtures {

	public static final UUID USER_ID = UUID.randomUUID();
	public static final MutableClock CLOCK = new MutableClock();

	@Bean
	@Primary
	Clock fixtureClock() {
		return CLOCK;
	}

	/** Test login with the production session filters and whichever clock the test uses. */
	@TestConfiguration(proxyBeanMethods = false)
	@Import(FixtureController.class)
	public static class Login {
		@Bean
		@Order(0)
		SecurityFilterChain fixtureLoginChain(HttpSecurity http, SecurityConfiguration configuration,
				SessionPolicy policy, HttpSessionCsrfTokenRepository csrf, HttpSessionSecurityContextRepository contexts,
				AuthDeviceSessions devices, org.springframework.core.env.Environment environment,
                com.overload.overload_server.auth.email.LocalCatalogLogin catalogLogin, org.springframework.beans.factory.ObjectProvider<com.overload.overload_server.admin.AdminAccess> adminAccess,
                com.overload.overload_server.workoutsession.WorkoutSessionService workouts) throws Exception {
			http.securityMatcher("/__test__/login")
					.authorizeHttpRequests(authorize -> authorize.requestMatchers("/__test__/login").permitAll());
			return configuration.securityFilterChain(http, policy, csrf, contexts, devices, environment, catalogLogin, adminAccess, workouts);
		}
	}

	@RestController
	public static class FixtureController {
		private final VerifiedSessionLogin login;
		private final SessionReauthentication sessions;
		private final TransactionTemplate transaction;
		private final SessionPolicy policy;

		FixtureController(VerifiedSessionLogin login, SessionReauthentication sessions, PlatformTransactionManager manager, SessionPolicy policy) {
			this.login = login;
			this.sessions = sessions;
			this.transaction = new TransactionTemplate(manager);
			this.policy = policy;
		}

		@PostMapping("/__test__/login")
		ResponseEntity<Void> login(HttpServletRequest request, HttpServletResponse response,
				@RequestParam(required = false) UUID deviceId, @RequestParam(required = false) UUID userId) {
			login.establish(request, response, userId == null ? USER_ID : userId, deviceId == null ? UUID.randomUUID() : deviceId, null);
			return ResponseEntity.noContent().build();
		}

		@PostMapping({"/__test__/reauthenticate", "/__test__/rotate"})
		ResponseEntity<Void> reauthenticate(HttpServletRequest request, HttpServletResponse response) {
			var snapshot = sessions.capture(request, USER_ID);
			var rotation = transaction.execute(status -> sessions.rotate(snapshot));
			sessions.complete(request, response, rotation);
			return ResponseEntity.noContent().build();
		}

		@PostMapping("/__test__/mutate")
		ResponseEntity<Void> mutate() {
			return ResponseEntity.noContent().build();
		}

		@GetMapping("/__test__/me")
		Map<String, Object> me(@AuthenticationPrincipal SessionPrincipal principal, HttpServletRequest request) {
			var metadata = (SessionMetadata) request.getSession().getAttribute(SessionMetadata.ATTRIBUTE);
			return Map.of("userId", principal.userId(), "loginStartedAt", metadata.loginStartedAt(),
					"absoluteExpiresAt", metadata.absoluteExpiresAt(), "reauthenticatedAt", metadata.reauthenticatedAt());
		}

		@GetMapping("/__test__/sensitive")
		ResponseEntity<Void> sensitive(HttpServletRequest request) {
			return ResponseEntity.status(policy.hasRecentReauthentication(request.getSession(false)) ? 204 : 403).build();
		}

		@GetMapping("/__test__/denied")
		void denied() {
			throw new AccessDeniedException("test authorization denial");
		}
	}

	public static final class MutableClock extends Clock {
		private final AtomicReference<Instant> instant = new AtomicReference<>(Instant.now());

		public void reset() {
			instant.set(Instant.now().truncatedTo(java.time.temporal.ChronoUnit.SECONDS));
		}

		public void advance(Duration duration) {
			instant.updateAndGet(value -> value.plus(duration));
		}

		@Override
		public ZoneId getZone() {
			return ZoneOffset.UTC;
		}

		@Override
		public Clock withZone(ZoneId zone) {
			return this;
		}

		@Override
		public Instant instant() {
			return instant.get();
		}
	}

}
