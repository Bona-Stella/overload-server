package com.overload.overload_server.auth.email;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.UUID;

/** Offline maintenance entry point. All application instances must be stopped before running it. */
public final class EmailKeyRotation {
	private static final String KEY_CHECK = "SELECT key_check FROM email_key_configuration WHERE singleton FOR UPDATE";

	private EmailKeyRotation() { }

	public static void main(String[] args) {
		if (args.length != 1 || !args[0].equals("--offline")) {
			throw new IllegalArgumentException("Stop all application instances and explicitly select --offline");
		}
		try {
			var dir = Path.of(System.getenv("EMAIL_ROTATION_SECRETS_DIR"));
			var source = new DriverManagerDataSource(System.getenv("SPRING_DATASOURCE_URL"),
					System.getenv("SPRING_DATASOURCE_USERNAME"), read(dir, "SPRING_DATASOURCE_PASSWORD"));
			int rows = rotate(new JdbcTemplate(source), new DataSourceTransactionManager(source), keys(dir, "OLD_"), keys(dir, "NEW_"), Instant.now());
			System.out.println("Email key rotation committed. Updated rows: " + rows);
		} catch (Exception failure) {
			throw new IllegalStateException("Email rotation failed. Verify the maintenance prerequisites and key sets");
		}
	}

	private static String read(Path dir, String name) throws java.io.IOException {
		return Files.readString(dir.resolve(name)).strip();
	}

	private static EmailProtection keys(Path dir, String prefix) throws java.io.IOException {
		return new EmailProtection(read(dir,prefix + "EMAIL_AES_KEY"), read(dir,prefix + "EMAIL_SEARCH_HMAC_KEY"),
				Integer.parseInt(read(dir,prefix + "EMAIL_AES_KEY_VERSION")), read(dir,"OTP_HMAC_KEY"));
	}

	static int rotate(JdbcTemplate jdbc, PlatformTransactionManager manager, EmailProtection previous, EmailProtection next, Instant now) {
		return new TransactionTemplate(manager).execute(status -> {
			jdbc.execute("SET LOCAL lock_timeout = '5s'");
			EmailKeyConfiguration.verify(previous, jdbc.queryForObject(KEY_CHECK, byte[].class));
			if (next.version() <= previous.version()) throw new IllegalArgumentException("Email key version must increase");
			if (!previous.keyCheck().equals(next.keyCheck())) retireExpiredOtpState(jdbc, now);

			int updated = rewrite(jdbc, "auth_identities", "subject", " WHERE provider = 'email'", previous, next);
			updated += rewrite(jdbc, "user_reauthentication_emails", "email_lookup", "", previous, next);
			updated += rewrite(jdbc, "reauth_email_candidates", "email_lookup", "", previous, next);
			var check = next.keyCheck();
			jdbc.update("UPDATE email_key_configuration SET key_check = ? WHERE singleton", next.encrypt(check, check));
			EmailKeyConfiguration.verify(next, jdbc.queryForObject(KEY_CHECK, byte[].class));
			return updated;
		});
	}

	private static void retireExpiredOtpState(JdbcTemplate jdbc, Instant now) {
		var cut = Timestamp.from(now);
		if (Boolean.TRUE.equals(jdbc.queryForObject("""
				SELECT EXISTS (SELECT FROM email_otp_challenges WHERE expires_at > ?)
				    OR EXISTS (SELECT FROM email_otp_limits WHERE failure_window_end > ? OR last_issued_at > ?)
				    OR EXISTS (SELECT FROM email_otp_rate_limits WHERE window_started_at > ?)
				    OR EXISTS (SELECT FROM reauth_email_candidates WHERE consumed_at IS NULL
				               AND invalidated_at IS NULL AND expires_at > ?)
				""", Boolean.class, cut, cut, Timestamp.from(now.minus(OtpChallenges.RESEND_DELAY)),
				Timestamp.from(now.minus(OtpChallenges.REQUEST_WINDOW)), cut))) {
			throw new IllegalStateException("Wait for outstanding authentication windows to expire");
		}
		jdbc.update("UPDATE email_otp_limits SET active_challenge_id = NULL");
		jdbc.update("DELETE FROM email_otp_login_claims");
		jdbc.update("DELETE FROM email_otp_challenges");
		jdbc.update("DELETE FROM email_otp_limits");
		jdbc.update("DELETE FROM email_otp_rate_limits");
	}

	private static int rewrite(JdbcTemplate jdbc, String table, String lookupColumn, String condition,
			EmailProtection previous, EmailProtection next) {
		var entries = jdbc.query("SELECT id, " + lookupColumn + ", email_ciphertext FROM " + table + condition,
				(row, index) -> new Entry(row.getObject(1, UUID.class), row.getString(2), row.getBytes(3)));
		for (var entry : entries) {
			var email = previous.decrypt(entry.ciphertext(), entry.lookup());
			var lookup = next.lookup(email);
			if (jdbc.update("UPDATE " + table + " SET " + lookupColumn + " = ?, email_ciphertext = ? WHERE id = ?",
					lookup, next.encrypt(email, lookup), entry.id()) != 1) {
				throw new IllegalStateException("Stored email changed during offline rotation");
			}
		}
		return entries.size();
	}

	private record Entry(UUID id, String lookup, byte[] ciphertext) { }
}
