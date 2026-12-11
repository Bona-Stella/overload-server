package com.overload.overload_server.auth.email;

import com.overload.overload_server.auth.google.GooglePendingInvalidation;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Clock;
import java.time.temporal.ChronoUnit;

@Configuration(proxyBeanMethods = false)
@EnableScheduling
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
class TemporaryAuthCleanupJob {
	private static final Logger log = LoggerFactory.getLogger(TemporaryAuthCleanupJob.class);
	private final JdbcTemplate jdbc;
	private final EmailOtpRepository otp;
	private final ReauthenticationEmails contacts;
	private final GooglePendingInvalidation google;
	private final Clock clock;
	private final TransactionTemplate transaction;

	TemporaryAuthCleanupJob(JdbcTemplate jdbc, ReauthenticationEmails contacts, GooglePendingInvalidation google,
			Clock clock, PlatformTransactionManager manager) {
		this.jdbc = jdbc;
		this.otp = new EmailOtpRepository(jdbc);
		this.contacts = contacts;
		this.google = google;
		this.clock = clock;
		this.transaction = new TransactionTemplate(manager);
	}

	@Scheduled(cron = "${overload.auth.cleanup.cron:0 30 3 * * *}")
	void cleanExpired() {
		try {
			var now = clock.instant().truncatedTo(ChronoUnit.MILLIS);
			var deleted = transaction.execute(status -> {
				jdbc.execute("SET LOCAL lock_timeout = '250ms'");
				return new Deleted(contacts.deleteFinishedCandidates(now), otp.deleteExpiredChallenges(now),
						otp.deleteExpiredLimits(now), otp.deleteExpiredRateLimits(now), google.deleteExpired(now));
			});
			log.info("Temporary authentication cleanup succeeded: {}", deleted);
		} catch (RuntimeException failure) {
			log.warn("Temporary authentication cleanup failed");
		}
	}

	private record Deleted(int candidates, int challenges, int guards, int rateLimits, int googleAttempts) { }
}
