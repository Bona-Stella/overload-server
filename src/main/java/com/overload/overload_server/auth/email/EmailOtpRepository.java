package com.overload.overload_server.auth.email;

import org.springframework.core.serializer.support.DeserializingConverter;
import org.springframework.jdbc.core.JdbcTemplate;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

final class EmailOtpRepository {
	private final JdbcTemplate jdbc;
	EmailOtpRepository(JdbcTemplate jdbc) { this.jdbc = jdbc; }

	Rate rate(OtpPurpose purpose, String key, int limit, Duration window, Instant now) {
		List<Map<String, Object>> rows;
		do {
			jdbc.update("""
					INSERT INTO email_otp_rate_limits (bucket_key, purpose, window_started_at, hits)
					VALUES (?, ?, ?, 0) ON CONFLICT DO NOTHING
					""", key, purpose.name(), Timestamp.from(now));
			rows = jdbc.queryForList("""
					SELECT window_started_at, hits FROM email_otp_rate_limits
					WHERE bucket_key = ? AND purpose = ? FOR UPDATE
					""", key, purpose.name());
			// An expired row can be removed between the insert conflict and the row lock.
		} while (rows.isEmpty());
		var state = rows.getFirst();
		var started = ((Timestamp) state.get("window_started_at")).toInstant();
		int hits = (Integer) state.get("hits");
		if (!now.isBefore(started.plus(window))) { started = now; hits = 0; }
		if (hits >= limit) return new Rate(true, started.plus(window));
		jdbc.update("""
				UPDATE email_otp_rate_limits SET window_started_at = ?, hits = ? WHERE bucket_key = ? AND purpose = ?
				""", Timestamp.from(started), hits + 1, key, purpose.name());
		return new Rate(false, hits + 1 == limit ? started.plus(window) : Instant.MIN);
	}

	IssuanceLimits currentIssuanceLimits(OtpPurpose purpose, String key, String emailBucket, String recipientBucket, Instant now) {
		return jdbc.queryForObject("""
				SELECT budget.started, g.last_issued_at, g.failed_attempts, g.failure_window_end
				FROM (SELECT max(window_started_at) AS started FROM email_otp_rate_limits
				      WHERE purpose = ? AND bucket_key IN (?, ?) AND hits >= 5) budget
				LEFT JOIN email_otp_limits g ON g.email_key = ? AND g.purpose = ?
				""", (row, index) -> {
			var started = row.getTimestamp(1);
			var issued = row.getTimestamp(2);
			var failure = row.getInt(3) >= 5 ? row.getTimestamp(4).toInstant() : Instant.MIN;
			var budget = started == null ? Instant.MIN : started.toInstant().plus(OtpChallenges.REQUEST_WINDOW);
			return new IssuanceLimits(issued == null ? Instant.MIN : issued.toInstant().plus(OtpChallenges.RESEND_DELAY),
					OtpChallenges.later(failure, budget, now));
		}, purpose.name(), emailBucket, recipientBucket, key, purpose.name());
	}

	record Rate(boolean blocked, Instant until) {
		static final Rate OPEN = new Rate(false, Instant.MIN);
	}
	record IssuanceLimits(Instant cooldownUntil, Instant limitUntil) {}

	Guard lock(OtpPurpose purpose, String emailKey, Instant now) {
		List<Guard> rows;
		do {
			jdbc.update("""
					INSERT INTO email_otp_limits (email_key, purpose, failure_window_end)
					VALUES (?, ?, ?) ON CONFLICT DO NOTHING
					""", emailKey, purpose.name(), Timestamp.from(now.plus(Duration.ofMinutes(30))));
			rows = jdbc.query("""
					SELECT active_challenge_id, last_issued_at, failed_attempts, failure_window_end
					FROM email_otp_limits WHERE email_key = ? AND purpose = ? FOR UPDATE
					""", (row, index) -> new Guard(row.getObject(1, UUID.class),
					row.getTimestamp(2) == null ? null : row.getTimestamp(2).toInstant(), row.getInt(3), row.getTimestamp(4).toInstant()),
					emailKey, purpose.name());
		} while (rows.isEmpty());
		var guard = rows.getFirst();
		if (!now.isBefore(guard.failureWindowEnd())) {
			jdbc.update("""
					UPDATE email_otp_limits SET failed_attempts = 0, failure_window_end = ? WHERE email_key = ? AND purpose = ?
					""", Timestamp.from(now.plus(Duration.ofMinutes(30))), emailKey, purpose.name());
			return new Guard(guard.activeId(), guard.lastIssuedAt(), 0, now.plus(Duration.ofMinutes(30)));
		}
		return guard;
	}

	void reserve(UUID id, OtpChallenges.Context context, byte[] verifier, Instant now, long loginGeneration) {
		jdbc.update("""
				UPDATE email_otp_challenges SET state = 'REVOKED'
				WHERE email_key = ? AND purpose = ? AND state IN ('PENDING', 'ACTIVE')
				""", context.emailKey(), context.purpose().name());
		jdbc.update("""
				INSERT INTO email_otp_challenges
				(id, email_key, purpose, binding_hash, verifier, state, issued_at, expires_at, reauth_user_id, reauth_identity_id, reauth_contact_id, login_generation)
				VALUES (?, ?, ?, ?, ?, 'PENDING', ?, ?, ?, ?, ?, ?)
				""", id, context.emailKey(), context.purpose().name(), context.bindingHash(), verifier,
				Timestamp.from(now), Timestamp.from(now.plus(OtpChallenges.VALIDITY)), context.userId(), context.identityId(), context.contactId(), loginGeneration);
		jdbc.update("""
				UPDATE email_otp_limits SET active_challenge_id = ?, last_issued_at = ? WHERE email_key = ? AND purpose = ?
				""", id, Timestamp.from(now), context.emailKey(), context.purpose().name());
	}

	boolean activate(UUID id, OtpChallenges.Context context, Instant now) {
		return jdbc.update("""
				UPDATE email_otp_challenges SET state = 'ACTIVE', accepted_at = ?
				WHERE id = ? AND email_key = ? AND purpose = ? AND state = 'PENDING' AND expires_at > ?
				AND id = (SELECT active_challenge_id FROM email_otp_limits WHERE email_key = ? AND purpose = ?)
				""", Timestamp.from(now), id, context.emailKey(), context.purpose().name(), Timestamp.from(now),
				context.emailKey(), context.purpose().name()) == 1;
	}

	void deliveryFailed(UUID id, OtpPurpose purpose) {
		jdbc.update("UPDATE email_otp_challenges SET state = 'FAILED' WHERE id = ? AND purpose = ? AND state = 'PENDING'", id, purpose.name());
	}

	Optional<Challenge> challenge(UUID id, OtpChallenges.Context context) {
		return jdbc.query("""
				SELECT state, expires_at, binding_hash, verifier, failed_attempts, reauth_user_id, reauth_identity_id, reauth_contact_id, login_generation
				FROM email_otp_challenges WHERE id = ? AND email_key = ? AND purpose = ?
				""", (row, index) -> new Challenge(row.getString(1), row.getTimestamp(2).toInstant(), row.getString(3),
				row.getBytes(4), row.getInt(5), row.getObject(6, UUID.class), row.getObject(7, UUID.class), row.getObject(8, UUID.class), row.getLong(9)),
				id, context.emailKey(), context.purpose().name()).stream().findFirst();
	}

	void failedAttempt(OtpChallenges.Context context, UUID id) {
		jdbc.update("""
				UPDATE email_otp_limits SET failed_attempts = LEAST(5, failed_attempts + 1) WHERE email_key = ? AND purpose = ?
				""", context.emailKey(), context.purpose().name());
		jdbc.update("""
				UPDATE email_otp_challenges SET failed_attempts = LEAST(5, failed_attempts + 1) WHERE email_key = ? AND purpose = ? AND id = ?
				""", context.emailKey(), context.purpose().name(), id);
	}

	void consume(UUID id, OtpPurpose purpose, Instant now) {
		if (jdbc.update("""
				UPDATE email_otp_challenges SET state = 'CONSUMED', consumed_at = ?, verifier = ?
				WHERE id = ? AND purpose = ? AND state = 'ACTIVE'
				""", Timestamp.from(now), new byte[32], id, purpose.name()) != 1) { throw new OtpFailure(401, "OTP_INVALID"); }
	}

	boolean claimBrowser(String bindingHash, UUID id, Instant now) {
		return jdbc.update("""
				INSERT INTO email_otp_login_claims (binding_hash, challenge_id, claimed_at)
				SELECT ?, id, ? FROM email_otp_challenges WHERE id = ? AND purpose = 'LOGIN'
				ON CONFLICT DO NOTHING
				""", bindingHash, Timestamp.from(now), id) == 1;
	}
	void releaseBrowser(UUID id) { jdbc.update("DELETE FROM email_otp_login_claims WHERE challenge_id = ?", id); }

	void lockLoginSession(String sessionId) {
		// A request that already holds the old HTTP session cannot claim a login after that session is deleted.
		if (jdbc.queryForList("""
				SELECT primary_id FROM spring_session
				WHERE session_id = ? AND principal_name IS NULL AND expiry_time > ? FOR KEY SHARE
				""", String.class, sessionId, System.currentTimeMillis()).isEmpty()) {
			throw new OtpFailure(401, "OTP_INVALID");
		}
	}

	int deleteExpiredChallenges(Instant now) {
		var expired = jdbc.queryForList("""
				SELECT c.id
				FROM email_otp_challenges c
				JOIN email_otp_limits l USING (email_key, purpose)
				WHERE c.expires_at <= ?
				FOR UPDATE OF l, c SKIP LOCKED
				""", UUID.class, Timestamp.from(now));
		if (expired.isEmpty()) return 0;

		// Re-read after locking the OTP guards so a claim committed just before a lock is visible.
		var ids = expired.toArray(UUID[]::new);
		var claims = jdbc.query("""
				SELECT challenge_id, binding_hash FROM email_otp_login_claims WHERE challenge_id = ANY (?)
				""", (row, index) -> new LoginClaim(row.getObject(1, UUID.class), row.getString(2)), (Object) ids);
		var liveClaims = new HashSet<String>();
		if (!claims.isEmpty()) {
			// Claims may outlive their OTP while the anonymous session can still complete or recover a login.
			var deserializer = new DeserializingConverter();
			jdbc.query("SELECT attribute_bytes FROM spring_session_attributes WHERE attribute_name = ?", row -> {
				if (!(deserializer.convert(row.getBytes(1)) instanceof String nonce)) {
					throw new IllegalStateException("Invalid OTP browser binding");
				}
				liveClaims.add(OtpCrypto.identifier("browser", nonce));
			}, EmailOtpController.BROWSER_NONCE);
		}
		var protectedIds = new HashSet<UUID>();
		for (var claim : claims) {
			if (liveClaims.contains(claim.binding())) protectedIds.add(claim.challengeId());
		}
		ids = Arrays.stream(ids).filter(id -> !protectedIds.contains(id)).toArray(UUID[]::new);
		if (ids.length == 0) return 0;
		jdbc.update("UPDATE email_otp_limits SET active_challenge_id = NULL WHERE active_challenge_id = ANY (?)", (Object) ids);
		jdbc.update("DELETE FROM email_otp_login_claims WHERE challenge_id = ANY (?)", (Object) ids);
		return jdbc.update("DELETE FROM email_otp_challenges WHERE id = ANY (?)", (Object) ids);
	}

	int deleteExpiredLimits(Instant now) {
		return jdbc.update("""
				WITH expired AS (
				    SELECT l.email_key, l.purpose FROM email_otp_limits l
				    WHERE l.failure_window_end <= ? AND (l.last_issued_at IS NULL OR l.last_issued_at <= ?)
				    AND l.active_challenge_id IS NULL
				    AND NOT EXISTS (SELECT 1 FROM email_otp_challenges c
				                    WHERE c.email_key = l.email_key AND c.purpose = l.purpose)
				    FOR UPDATE OF l SKIP LOCKED
				)
				DELETE FROM email_otp_limits l USING expired e
				WHERE l.email_key = e.email_key AND l.purpose = e.purpose
				""", Timestamp.from(now), Timestamp.from(now.minus(OtpChallenges.RESEND_DELAY)));
	}

	int deleteExpiredRateLimits(Instant now) {
		// The hashed key hides the scope. Use the longest window to preserve every request and verification budget.
		return jdbc.update("""
				WITH expired AS (
				    SELECT bucket_key, purpose FROM email_otp_rate_limits
				    WHERE window_started_at <= ? FOR UPDATE SKIP LOCKED
				)
				DELETE FROM email_otp_rate_limits l USING expired e
				WHERE l.bucket_key = e.bucket_key AND l.purpose = e.purpose
				""", Timestamp.from(now.minus(OtpChallenges.REQUEST_WINDOW)));
	}

	static long secondsUntil(Instant now, Instant until) { return Math.max(1, (Duration.between(now, until).toMillis() + 999) / 1000); }
	private record LoginClaim(UUID challengeId, String binding) { }
	record Guard(UUID activeId, Instant lastIssuedAt, int failures, Instant failureWindowEnd) { }
	record Challenge(String state, Instant expiresAt, String bindingHash, byte[] verifier, int failures, UUID userId, UUID identityId, UUID contactId, long loginGeneration) {
		@Override public String toString() { return "Challenge[redacted]"; }
	}
}
