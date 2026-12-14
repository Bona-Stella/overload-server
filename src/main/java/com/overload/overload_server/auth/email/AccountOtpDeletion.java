package com.overload.overload_server.auth.email;

import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.util.UUID;
import java.util.HashSet;

@Repository
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
public class AccountOtpDeletion {
	private final JdbcTemplate jdbc;
	private final EmailProtection protection;

	AccountOtpDeletion(JdbcTemplate jdbc, EmailProtection protection) {
		this.jdbc = jdbc;
		this.protection = protection;
	}

	/** Caller holds the login boundary and the user's row lock. */
	@Transactional(propagation = Propagation.MANDATORY)
	public void delete(UUID owner) {
		var scopedKeys = new HashSet<>(jdbc.queryForList("""
				SELECT DISTINCT email_key FROM email_otp_challenges WHERE reauth_user_id = ?
				""", String.class, owner));
		scopedKeys.add(OtpChallenges.changeEmailKey(protection, owner));
		var contactLookups = jdbc.queryForList("""
				SELECT email_lookup FROM user_reauthentication_emails WHERE user_id = ?
				UNION SELECT email_lookup FROM reauth_email_candidates WHERE user_id = ?
				""", String.class, owner, owner);
		for (var lookup : contactLookups) {
			scopedKeys.add(OtpChallenges.emailKey(protection, lookup, owner, false));
			scopedKeys.add(OtpChallenges.emailKey(protection, lookup, owner, true));
		}
		var loginKeys = new HashSet<String>();
		for (var lookup : jdbc.queryForList("SELECT subject FROM auth_identities WHERE user_id = ? AND provider = 'email'",
				String.class, owner)) {
			loginKeys.add(lookup);
			loginKeys.add(OtpChallenges.emailKey(protection, lookup, null, true));
		}
		var challengeIds = jdbc.queryForList("""
				SELECT id FROM email_otp_challenges WHERE reauth_user_id = ?
				UNION ALL
				SELECT id FROM email_otp_challenges WHERE purpose = 'LOGIN' AND email_key = ANY (?::char(64)[])
				""", UUID.class, owner, (Object) loginKeys.toArray(String[]::new)).toArray(UUID[]::new);
		jdbc.update("UPDATE email_otp_limits SET active_challenge_id = NULL WHERE active_challenge_id = ANY (?)",
				(Object) challengeIds);
		jdbc.update("DELETE FROM email_otp_login_claims WHERE challenge_id = ANY (?)", (Object) challengeIds);
		jdbc.update("DELETE FROM email_otp_challenges WHERE id = ANY (?)", (Object) challengeIds);

		// Address/IP budgets are shared. Only remove the buckets hashed with this user's UUID.
		for (var key : scopedKeys) {
			jdbc.update("""
					DELETE FROM email_otp_limits WHERE purpose IN ('REAUTH', 'CONTACT_ENROLL', 'CONTACT_CHANGE') AND email_key = ?
					""", key);
			jdbc.update("""
					DELETE FROM email_otp_rate_limits
					WHERE purpose IN ('REAUTH', 'CONTACT_ENROLL', 'CONTACT_CHANGE') AND bucket_key IN (?, ?, ?)
					""", protection.digest("request-email", key), protection.digest("verify-email", key),
					protection.digest("local-catalog-verify-email", key));
		}
	}
}
