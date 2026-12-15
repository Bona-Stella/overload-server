package com.overload.overload_server.auth.email;

import com.overload.overload_server.account.AccountProvisioningService;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;

import java.net.http.HttpClient;
import java.time.Clock;
import java.time.Duration;

@Configuration(proxyBeanMethods = false)
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
public class EmailOtpConfiguration {

	@Bean(destroyMethod = "close")
	HttpClient resendHttpClient() {
		return HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(3)).build();
	}

	@Bean
	@ConditionalOnMissingBean(OtpEmailSender.class)
	OtpEmailSender resendOtpEmailSender(@Value("${OTP_EMAIL_ENABLED:false}") String enabled,
			@Value("${OVERLOAD_RESEND_API_KEY:}") String apiKey, @Value("${OVERLOAD_RESEND_FROM_EMAIL:}") String from,
			HttpClient resendHttpClient) {
		return new ResendOtpEmailSender(Boolean.parseBoolean(enabled), apiKey, from, resendHttpClient);
	}

	@Bean
	LocalCatalogLogin localCatalogLogin(Environment env, JdbcTemplate jdbc, @Value("${OTP_HMAC_KEY:}") String key) {
		return LocalCatalogLogin.configure(env, jdbc, new OtpCrypto(key));
	}

	@Bean
	ReauthenticationEmails reauthenticationEmails(JdbcTemplate jdbc, PlatformTransactionManager manager, Clock clock,
			LocalCatalogLogin local, EmailProtection protection) {
		return new ReauthenticationEmails(jdbc, manager, clock, local, protection);
	}

	@Bean
	EmailOtpService emailOtpService(JdbcTemplate jdbc, PlatformTransactionManager manager,
			@Value("${OTP_HMAC_KEY:}") String key, OtpEmailSender sender,
			AccountProvisioningService accounts, Clock clock, LocalCatalogLogin local, EmailProtection protection) {
		var crypto = new OtpCrypto(key);
		return new EmailOtpService(jdbc, manager, crypto, sender, accounts, clock, local, protection);
	}

}
