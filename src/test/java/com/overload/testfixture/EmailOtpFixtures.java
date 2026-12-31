package com.overload.testfixture;

import com.overload.overload_server.auth.email.OtpEmailSender;
import com.overload.overload_server.security.SessionPrincipal;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;

import java.time.Clock;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;

@TestConfiguration(proxyBeanMethods = false)
public class EmailOtpFixtures {
	public static Map<String, Object> signupRequest(String email) {
		return Map.of("email", email, "signupDocuments",
				Map.of("termsVersion", "1.0", "privacyNoticeVersion", "1.0"));
	}

    public static void insertMember(org.springframework.context.ApplicationContext app, java.util.UUID id) {
        var jdbc = app.getBean(JdbcTemplate.class);
        new org.springframework.transaction.support.TransactionTemplate(app.getBean(org.springframework.transaction.PlatformTransactionManager.class))
                .executeWithoutResult(status -> {
                    if (jdbc.update("INSERT INTO users (id) VALUES (?) ON CONFLICT DO NOTHING",id) == 1)
                        insertEmailIdentity(jdbc,app.getBean(com.overload.overload_server.auth.email.EmailProtection.class),id,id+"@example.test");
                });
    }

	public static java.util.UUID insertEmailIdentity(JdbcTemplate jdbc,
			com.overload.overload_server.auth.email.EmailProtection protection, java.util.UUID user, String email) {
		return insertEmailIdentity(jdbc, protection, java.util.UUID.randomUUID(), user, email);
	}

	public static java.util.UUID insertEmailIdentity(JdbcTemplate jdbc,
			com.overload.overload_server.auth.email.EmailProtection protection, java.util.UUID id, java.util.UUID user, String email) {
		var normalized = com.overload.overload_server.account.VerifiedIdentity.email(email).subject();
		var lookup = protection.lookup(normalized);
		jdbc.update("""
				INSERT INTO auth_identities(id,user_id,provider,issuer,subject,email_ciphertext)
				VALUES (?,?,'email','overload:email',?,?)
				""", id, user, lookup, protection.encrypt(normalized, lookup));
		return id;
	}

	public static final SecurityFixtures.MutableClock CLOCK = new SecurityFixtures.MutableClock();

	@Bean
	@Primary
	Clock otpTestClock() { return CLOCK; }

	public static OtpEmailSender.Message message(UUID issuance, String recipient, String code, com.overload.overload_server.auth.email.OtpPurpose purpose) {
		return new OtpEmailSender.Message(issuance, recipient, code, purpose, CLOCK.instant(),
				new com.overload.overload_server.auth.email.AuthEmailRequest(null, null));
	}

	@Bean
	@Primary
	FakeSender fakeSender() { return new FakeSender(); }

	public static final class FakeSender implements OtpEmailSender {
		public final Map<UUID, Message> messages = new ConcurrentHashMap<>();
		public volatile String mode = "ACCEPT";
		public volatile boolean available = true;
		public volatile Consumer<Message> action;
		public final java.util.Queue<ContactChanged> contactNotices = new java.util.concurrent.ConcurrentLinkedQueue<>();
		public volatile Consumer<ContactChanged> noticeAction;

		public void reset() {
			messages.clear(); mode = "ACCEPT"; available = true; action = null;
			contactNotices.clear(); noticeAction = null;
		}

		@Override public boolean ready() { return available; }

		@Override public void sendContactChanged(ContactChanged message) {
			if (TransactionSynchronizationManager.isActualTransactionActive()) {
				throw new AssertionError("Security notice must be outside a database transaction");
			}
			contactNotices.add(message);
			var callback = noticeAction;
			if (callback != null) callback.accept(message);
		}

		@Override public void send(Message message) {
			var callback = action;
			if (TransactionSynchronizationManager.isActualTransactionActive()) {
				throw new AssertionError("Network sender must be outside a database transaction");
			}
			messages.put(message.issuanceId(), message);
			if (callback != null) { callback.accept(message); }
			if ("CRASH".equals(mode)) { throw new SimulatedCrash(); }
			if (!"ACCEPT".equals(mode)) { throw new IllegalStateException("Simulated mail failure"); }
		}
	}

	public static final class SimulatedCrash extends Error {
		public SimulatedCrash() { super("Simulated interruption after mail intent"); }
	}

	@RestController
	public static class OtpProbe {
		private final JdbcTemplate jdbc;
		public OtpProbe(JdbcTemplate jdbc) { this.jdbc = jdbc; }

		@GetMapping("/__otp_test__/me")
		Map<String, Object> me(@AuthenticationPrincipal SessionPrincipal principal) {
			return jdbc.queryForMap("SELECT id, data_generation FROM users WHERE id = ?", principal.userId());
		}

		@PostMapping("/__otp_test__/mutate")
		ResponseEntity<Void> mutate() { return ResponseEntity.noContent().build(); }
	}

}
