package com.overload.overload_server.auth.email;

import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.util.UUID;

@Repository
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
public class AccountOtpDeletion {
	private final JdbcTemplate jdbc;

	AccountOtpDeletion(JdbcTemplate jdbc) {
		this.jdbc = jdbc;
	}

	/** Caller holds the login boundary and the user's row lock. */
	@Transactional(propagation = Propagation.MANDATORY)
	public void delete(UUID owner) {
		var scopedAddresses = jdbc.queryForList("""
				SELECT recipient FROM email_otp_challenges WHERE reauth_user_id = ?
				UNION SELECT email FROM user_reauthentication_emails WHERE user_id = ?
				UNION SELECT email FROM reauth_email_candidates WHERE user_id = ?
				""", String.class, owner, owner, owner);
		var challengeIds = jdbc.queryForList("""
				SELECT id FROM email_otp_challenges WHERE reauth_user_id = ?
				UNION ALL
				SELECT c.id FROM email_otp_challenges c JOIN auth_identities a ON c.recipient = a.subject
				WHERE c.purpose = 'LOGIN' AND a.user_id = ? AND a.provider = 'email' AND a.issuer = 'overload:email'
				""", UUID.class, owner, owner).toArray(UUID[]::new);
		jdbc.update("UPDATE email_otp_limits SET active_challenge_id = NULL WHERE active_challenge_id = ANY (?)",
				(Object) challengeIds);
		jdbc.update("DELETE FROM email_otp_login_claims WHERE challenge_id = ANY (?)", (Object) challengeIds);
		jdbc.update("DELETE FROM email_otp_challenges WHERE id = ANY (?)", (Object) challengeIds);

		// Address/IP budgets are shared. Only remove the buckets hashed with this user's UUID.
		for (var address : scopedAddresses) {
			var scope = owner + "\n" + address;
			jdbc.update("""
					DELETE FROM email_otp_limits WHERE purpose IN ('REAUTH', 'CONTACT_ENROLL') AND email_key = ?
					""", OtpCrypto.identifier("email", scope));
			jdbc.update("""
					DELETE FROM email_otp_rate_limits
					WHERE purpose IN ('REAUTH', 'CONTACT_ENROLL') AND bucket_key IN (?, ?)
					""", OtpCrypto.identifier("request-email", scope), OtpCrypto.identifier("verify-email", scope));
		}
	}
}
