package com.overload.overload_server.auth.email;

import com.overload.overload_server.auth.google.GooglePendingInvalidation;
import com.overload.overload_server.observability.JobObservability;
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
	private final JdbcTemplate jdbc;
	private final EmailOtpRepository otp;
	private final ReauthenticationEmails contacts;
	private final GooglePendingInvalidation google;
	private final Clock clock;
	private final JobObservability jobs;
	private final TransactionTemplate transaction;

	TemporaryAuthCleanupJob(JdbcTemplate jdbc, ReauthenticationEmails contacts, GooglePendingInvalidation google,
			Clock clock, PlatformTransactionManager manager, JobObservability jobs) {
		this.jdbc = jdbc;
		this.otp = new EmailOtpRepository(jdbc);
		this.contacts = contacts;
		this.google = google;
		this.clock = clock;
		this.jobs = jobs;
		this.transaction = new TransactionTemplate(manager);
	}

	@Scheduled(cron = "${overload.auth.cleanup.cron:0 30 3 * * *}")
	void cleanExpired() {
		try {
			jobs.run("auth-cleanup", () -> {
				var now = clock.instant().truncatedTo(ChronoUnit.MILLIS);
				return transaction.execute(status -> {
					jdbc.execute("SET LOCAL lock_timeout = '250ms'");
					return (long) contacts.deleteFinishedCandidates(now) + otp.deleteExpiredChallenges(now)
							+ otp.deleteExpiredLimits(now) + otp.deleteExpiredRateLimits(now) + google.deleteExpired(now);
				});
			});
		} catch (RuntimeException failure) {
			// The next scheduled run retries; JobObservability already recorded the failed run.
		}
	}
}
