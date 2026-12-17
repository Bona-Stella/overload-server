package com.overload.overload_server.auth.email;

import org.springframework.beans.factory.InitializingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.boot.sql.init.dependency.DependsOnDatabaseInitialization;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.security.MessageDigest;
import java.nio.charset.StandardCharsets;

@Component
@DependsOnDatabaseInitialization
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
public final class EmailKeyConfiguration implements InitializingBean {
	private final JdbcTemplate jdbc;
	private final EmailProtection protection;

	EmailKeyConfiguration(JdbcTemplate jdbc, EmailProtection protection) {
		this.jdbc = jdbc;
		this.protection = protection;
	}

	@Override
	public void afterPropertiesSet() {
		initializeAndVerify(jdbc, protection);
	}

	public static void initializeAndVerify(JdbcTemplate jdbc, EmailProtection protection) {
		var check = protection.keyCheck();
		jdbc.update("""
				INSERT INTO email_key_configuration (key_check)
				SELECT ? WHERE NOT EXISTS (SELECT FROM auth_identities WHERE provider = 'email')
				AND NOT EXISTS (SELECT FROM user_reauthentication_emails)
				AND NOT EXISTS (SELECT FROM reauth_email_candidates)
				AND NOT EXISTS (SELECT FROM email_otp_limits)
				AND NOT EXISTS (SELECT FROM email_otp_rate_limits)
				ON CONFLICT DO NOTHING
				""",
				protection.encrypt(check, check));
		verify(protection, jdbc.queryForObject("SELECT key_check FROM email_key_configuration WHERE singleton", byte[].class));
	}

	static void verify(EmailProtection protection, byte[] stored) {
		var check = protection.keyCheck();
		if (!MessageDigest.isEqual(check.getBytes(StandardCharsets.UTF_8),
				protection.decrypt(stored, check).getBytes(StandardCharsets.UTF_8))) {
			throw new IllegalStateException("Email protection key check failed");
		}
	}
}
