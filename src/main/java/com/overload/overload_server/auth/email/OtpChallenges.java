package com.overload.overload_server.auth.email;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.security.MessageDigest;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Objects;
import java.util.UUID;
import java.util.function.BiFunction;
import java.util.function.LongSupplier;
import java.util.function.Supplier;

/** Shared challenge mechanics only. Account provisioning belongs solely to the LOGIN caller. */
final class OtpChallenges {
	static final Duration VALIDITY = Duration.ofMinutes(5);
	static final Duration REQUEST_WINDOW = Duration.ofHours(1);
	static final Duration RESEND_DELAY = Duration.ofSeconds(60);
	private static final Duration VERIFICATION_WINDOW = Duration.ofMinutes(15);
	private static final int IP_VERIFICATION_LIMIT = 100;
	private static final int ACCOUNT_VERIFICATION_LIMIT = 20;
	private final EmailOtpRepository repository;
	private final TransactionTemplate transaction;
	private final OtpCrypto crypto;
	private final OtpEmailSender sender;
	private final Clock clock;
	private final LongSupplier lockLoginGeneration;
	private final EmailProtection protection;

	OtpChallenges(JdbcTemplate jdbc, PlatformTransactionManager manager, OtpCrypto crypto, OtpEmailSender sender, Clock clock,
			LongSupplier lockLoginGeneration, EmailProtection protection) {
		repository = new EmailOtpRepository(jdbc); transaction = new TransactionTemplate(manager);
		transaction.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
		this.crypto = crypto; this.sender = sender; this.clock = clock;
		this.lockLoginGeneration = lockLoginGeneration;
		this.protection = protection;
	}

	Issued request(Context context, AuthEmailRequest request, Runnable validateContext, Supplier<String> recipient) {
		return request(context, request, validateContext, now -> { }, recipient);
	}
	boolean ready(){return crypto.ready()&&sender.ready();}
	Issued request(Context context, AuthEmailRequest request, Runnable validateContext, java.util.function.Consumer<Instant> reserved,
			Supplier<String> recipient) {
		requireNoTransaction();
		if (!ready()) { throw new OtpFailure(503, "OTP_UNAVAILABLE"); }
		var requestedAt = clock.instant();
		var recipientBucket = context.purpose() == OtpPurpose.CONTACT_CHANGE
				? protection.digest("change-recipient", context.lookup()) : null;
		var emailBucket = protection.digest("request-email", context.emailKey());
		var reservation = transaction.execute(status -> {
			var ip = repository.rate(context.purpose(), OtpCrypto.identifier("request-ip", request.ip()), 20, REQUEST_WINDOW, now());
			if (ip.blocked()) {
				// An exhausted IP must not create, increment or lock any recipient guard.
				var current = repository.currentIssuanceLimits(context.purpose(), context.emailKey(), emailBucket, recipientBucket, now());
				return new Reservation(null, current.cooldownUntil(), later(ip.until(), current.limitUntil()));
			}
			validateContext.run();
			long loginGeneration = context.purpose() == OtpPurpose.LOGIN ? lockLoginGeneration.getAsLong() : 0;
			var now = now();
			var email = repository.rate(context.purpose(), emailBucket, 5, REQUEST_WINDOW, now);
			var target = recipientBucket == null ? EmailOtpRepository.Rate.OPEN
					: repository.rate(context.purpose(), recipientBucket, 5, REQUEST_WINDOW, now);
			var guard = repository.lock(context.purpose(), context.emailKey(), now);
			var cooldown = guard.lastIssuedAt() == null ? Instant.MIN : guard.lastIssuedAt().plus(RESEND_DELAY);
			var failures = guard.failures() >= 5 ? guard.failureWindowEnd() : Instant.MIN;
			var limit = later(ip.until(), email.until(), target.until(), failures);
			if (email.blocked() || target.blocked() || cooldown.isAfter(now) || failures.isAfter(now)) {
				return new Reservation(null, cooldown, limit);
			}
			var id = UUID.randomUUID(); var code = crypto.newCode();
			repository.reserve(id, context, crypto.verifier(context.purpose(), context.lookup(), id, code, context.bindingHash()), now, loginGeneration);
			reserved.accept(now);
			try {
				return new Reservation(new OtpEmailSender.Message(id, recipient.get(), code, context.purpose(), requestedAt, request), now.plus(RESEND_DELAY), limit);
			} catch (IllegalStateException unavailable) {
				throw new OtpFailure(503, "OTP_UNAVAILABLE");
			}
		});
		if (reservation.message() == null) {
			throw new OtpFailure(429, "OTP_RATE_LIMITED", reservation.waitAt(now()));
		}
		// No recipient: the challenge spends the same limits, but its code is never disclosed.
		try { if (reservation.message().recipient() != null) sender.send(reservation.message()); }
		catch (RuntimeException exception) {
			transaction.executeWithoutResult(status -> repository.deliveryFailed(reservation.message().issuanceId(), context.purpose()));
			throw new OtpFailure(503, "OTP_UNAVAILABLE", reservation.waitAt(now()));
		}
		boolean active = Boolean.TRUE.equals(transaction.execute(status -> {
			validateContext.run();
			var now = now();
			repository.lock(context.purpose(), context.emailKey(), now);
			return repository.activate(reservation.message().issuanceId(), context, now);
		}));
		if (!active) { throw new OtpFailure(503, "OTP_UNAVAILABLE", reservation.waitAt(now())); }
		return new Issued(reservation.message().issuanceId(), reservation.waitAt(now()));
	}

	UUID requestLocal(Context context, String code, Runnable validateContext, java.util.function.Consumer<Instant> reserved) {
		requireNoTransaction();
		if (!context.localLogin()) {
			throw new IllegalArgumentException("Fixed code requires an approved local context");
		}
		return transaction.execute(status -> {
			validateContext.run();
			long loginGeneration = context.purpose() == OtpPurpose.LOGIN ? lockLoginGeneration.getAsLong() : 0;
			var now = now();
			repository.lock(context.purpose(), context.emailKey(), now);
			var id = UUID.randomUUID();
			repository.reserve(id, context, crypto.verifier(context.purpose(), context.lookup(), id, code,
					context.bindingHash()), now, loginGeneration);
			reserved.accept(now);
			if (!repository.activate(id, context, now)) throw new OtpFailure(503, "OTP_UNAVAILABLE");
			return id;
		});
	}

	<T> T consume(Context context, UUID id, String code, String remoteIp, Runnable validateContext, BiFunction<Instant, Long, T> afterProof) {
		return consume(context, id, code, remoteIp, validateContext, afterProof, context.bindingHash());
	}

	<T> T consume(Context context, UUID id, String code, String remoteIp, Runnable validateContext,
			BiFunction<Instant, Long, T> afterProof, String browserClaim) {
		requireNoTransaction();
		if (id == null || code == null || !code.matches("[0-9]{6}")) { throw new OtpFailure(400, "INVALID_REQUEST"); }
		if (!crypto.ready()) { throw new OtpFailure(503, "OTP_UNAVAILABLE"); }
		var result = transaction.execute(status -> {
			var nowAtIp = now();
			var ip = repository.rate(context.purpose(), OtpCrypto.identifier(context.verificationScope("verify-ip"), remoteIp),
					IP_VERIFICATION_LIMIT, VERIFICATION_WINDOW, nowAtIp);
			if (ip.blocked()) return new Outcome<T>(null, EmailOtpRepository.secondsUntil(nowAtIp, ip.until()), false);
			// Bound OTP shares the account-first order with withdrawal and identity changes.
			validateContext.run();
			var now = now();
			var email = repository.rate(context.purpose(), protection.digest(context.verificationScope("verify-email"), context.emailKey()),
					ACCOUNT_VERIFICATION_LIMIT, VERIFICATION_WINDOW, now);
			var guard = repository.lock(context.purpose(), context.emailKey(), now);
			var challenge = repository.challenge(id, context);
			boolean matches = MessageDigest.isEqual(crypto.verifier(context.purpose(), context.lookup(), id, code, context.bindingHash()),
					challenge.map(EmailOtpRepository.Challenge::verifier).orElseGet(() -> new byte[32]));
			long retry = email.blocked() ? EmailOtpRepository.secondsUntil(now, email.until()) : 0;
			if (guard.failures() >= 5) { retry = Math.max(retry, EmailOtpRepository.secondsUntil(now, guard.failureWindowEnd())); }
			if (challenge.isPresent() && challenge.get().failures() >= 5 && now.isBefore(challenge.get().expiresAt())) {
				retry = Math.max(retry, EmailOtpRepository.secondsUntil(now, challenge.get().expiresAt()));
			}
			if (retry > 0) { return new Outcome<T>(null, retry, false); }
			boolean valid = matches && id.equals(guard.activeId()) && challenge.isPresent()
					&& "ACTIVE".equals(challenge.get().state()) && challenge.get().failures() < 5
					&& now.isBefore(challenge.get().expiresAt()) && challenge.get().bindingHash().equals(context.bindingHash())
					&& Objects.equals(challenge.get().userId(), context.userId()) && Objects.equals(challenge.get().identityId(), context.identityId())
					&& Objects.equals(challenge.get().contactId(), context.contactId());
			if (!valid) { repository.failedAttempt(context, id); return new Outcome<T>(null, 0, false); }
			if (context.purpose() == OtpPurpose.LOGIN && !repository.claimBrowser(browserClaim, id, now)) {
				return new Outcome<T>(null, 0, false);
			}
			repository.consume(id, context.purpose(), now);
			return new Outcome<>(afterProof.apply(now, challenge.orElseThrow().loginGeneration()), 0, true);
		});
		if (result.retryAfter() > 0) { throw new OtpFailure(429, "OTP_RATE_LIMITED", result.retryAfter()); }
		if (!result.valid()) { throw new OtpFailure(401, "OTP_INVALID"); }
		return result.value();
	}

	void limitPublicDemoLogin(String remoteIp, String lookup) {
		var delay = transaction.execute(status -> {
			var now = now();
			var ip = repository.rate(OtpPurpose.LOGIN, OtpCrypto.identifier("public-demo-verify-ip", remoteIp),
					IP_VERIFICATION_LIMIT, VERIFICATION_WINDOW, now);
			if (ip.blocked()) return EmailOtpRepository.secondsUntil(now, ip.until());
			var account = repository.rate(OtpPurpose.LOGIN, protection.digest("public-demo-verify-account", lookup),
					ACCOUNT_VERIFICATION_LIMIT, VERIFICATION_WINDOW, now);
			return account.blocked() ? EmailOtpRepository.secondsUntil(now, account.until()) : 0L;
		});
		if (delay > 0) throw new OtpFailure(429, "OTP_RATE_LIMITED", delay);
	}

	void releaseLogin(UUID id) { transaction.executeWithoutResult(status -> repository.releaseBrowser(id)); }
	void lockLoginSession(String sessionId) { repository.lockLoginSession(sessionId); }
	private Instant now() { return clock.instant().truncatedTo(ChronoUnit.MILLIS); }
	private static void requireNoTransaction() {
		if (TransactionSynchronizationManager.isActualTransactionActive()) { throw new IllegalStateException("OTP orchestration must run outside database transactions"); }
	}
	Context context(OtpPurpose purpose, String lookup, String bindingHash, UUID userId, UUID identityId, UUID contactId,
			boolean localLogin) {
		var key = purpose == OtpPurpose.CONTACT_CHANGE ? changeEmailKey(protection, userId) : emailKey(protection, lookup, userId, localLogin);
		return new Context(purpose, lookup, key, bindingHash,
				userId, identityId, contactId, localLogin);
	}
	static String changeEmailKey(EmailProtection protection, UUID userId) {
		return protection.digest("contact-change-owner", userId.toString());
	}

	static String emailKey(EmailProtection protection, String lookup, UUID userId, boolean localLogin) {
		if (userId == null && !localLogin) return lookup;
		return protection.digest(localLogin ? "local-catalog-email" : "email-guard", userId + "\n" + lookup);
	}
	record Context(OtpPurpose purpose, String lookup, String emailKey, String bindingHash, UUID userId, UUID identityId,
			UUID contactId, boolean localLogin) {
		String verificationScope(String scope) { return localLogin ? "local-catalog-" + scope : scope; }
		@Override public String toString() { return "OtpContext[redacted]"; }
	}
	static Instant later(Instant... values) {
		var latest = Instant.MIN;
		for (var value : values) if (value.isAfter(latest)) latest = value;
		return latest;
	}
	record Issued(UUID id, OtpRequestWait requestWait) { }
	private record Reservation(OtpEmailSender.Message message, Instant cooldown, Instant limit) {
		OtpRequestWait waitAt(Instant now) {
			return cooldown.isAfter(limit)
					? new OtpRequestWait("RESEND_COOLDOWN", cooldown, now)
					: new OtpRequestWait("REQUEST_LIMIT", limit, now);
		}
	}
	private record Outcome<T>(T value, long retryAfter, boolean valid) { }
}
