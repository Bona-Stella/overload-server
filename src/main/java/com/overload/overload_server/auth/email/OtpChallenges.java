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
	static final Duration REQUEST_WINDOW = Duration.ofHours(1);
	static final Duration RESEND_DELAY = Duration.ofSeconds(60);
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

	UUID request(Context context, String remoteIp, Runnable validateContext, Supplier<String> recipient) {
		return request(context,remoteIp,validateContext,now->{ },recipient);
	}
	boolean ready(){return crypto.ready()&&sender.ready();}
	UUID request(Context context,String remoteIp,Runnable validateContext,java.util.function.Consumer<Instant> reserved,
			Supplier<String> recipient) {
		requireNoTransaction();
		if (!ready()) { throw new OtpFailure(503, "OTP_UNAVAILABLE"); }
		var reservation = transaction.execute(status -> {
			long ip = repository.rate(context.purpose(), OtpCrypto.identifier("request-ip", remoteIp), 20, REQUEST_WINDOW, now());
			if (ip > 0) return new Reservation(null, ip);
			validateContext.run();
			long loginGeneration = context.purpose() == OtpPurpose.LOGIN ? lockLoginGeneration.getAsLong() : 0;
			var now = now();
			long email = repository.rate(context.purpose(), protection.digest("request-email", context.emailKey()), 5, REQUEST_WINDOW, now);
			long recipientWait = context.purpose() == OtpPurpose.CONTACT_CHANGE
					? repository.rate(context.purpose(), protection.digest("change-recipient", context.lookup()), 5, REQUEST_WINDOW, now) : 0;
			var guard = repository.lock(context.purpose(), context.emailKey(), now);
			long retry = Math.max(email, recipientWait);
			if (guard.failures() >= 5) { retry = Math.max(retry, EmailOtpRepository.secondsUntil(now, guard.failureWindowEnd())); }
			if (guard.lastIssuedAt() != null && now.isBefore(guard.lastIssuedAt().plus(RESEND_DELAY))) {
				retry = Math.max(retry, EmailOtpRepository.secondsUntil(now, guard.lastIssuedAt().plus(RESEND_DELAY)));
			}
			if (retry > 0) { return new Reservation(null, retry); }
			var id = UUID.randomUUID(); var code = crypto.newCode();
			repository.reserve(id, context, crypto.verifier(context.purpose(), context.lookup(), id, code, context.bindingHash()), now, loginGeneration);
			reserved.accept(now);
			try {
				return new Reservation(new OtpEmailSender.Message(id, recipient.get(), code, context.purpose()), 0);
			} catch (IllegalStateException unavailable) {
				throw new OtpFailure(503, "OTP_UNAVAILABLE");
			}
		});
		if (reservation.retryAfter() > 0) { throw new OtpFailure(429, "OTP_RATE_LIMITED", reservation.retryAfter()); }
		try { sender.send(reservation.message()); }
		catch (RuntimeException exception) {
			transaction.executeWithoutResult(status -> repository.deliveryFailed(reservation.message().issuanceId(), context.purpose()));
			throw new OtpFailure(503, "OTP_UNAVAILABLE");
		}
		boolean active = Boolean.TRUE.equals(transaction.execute(status -> {
			validateContext.run();
			var now = now();
			repository.lock(context.purpose(), context.emailKey(), now);
			return repository.activate(reservation.message().issuanceId(), context, now);
		}));
		if (!active) { throw new OtpFailure(503, "OTP_UNAVAILABLE"); }
		return reservation.message().issuanceId();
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
			long ip = repository.rate(context.purpose(), OtpCrypto.identifier(context.verificationScope("verify-ip"), remoteIp),
					100, Duration.ofMinutes(15), now());
			if (ip > 0) return new Outcome<T>(null, ip, false);
			// Bound OTP shares the account-first order with withdrawal and identity changes.
			validateContext.run();
			var now = now();
			long email = repository.rate(context.purpose(), protection.digest(context.verificationScope("verify-email"), context.emailKey()),
					20, Duration.ofMinutes(15), now);
			var guard = repository.lock(context.purpose(), context.emailKey(), now);
			var challenge = repository.challenge(id, context);
			boolean matches = MessageDigest.isEqual(crypto.verifier(context.purpose(), context.lookup(), id, code, context.bindingHash()),
					challenge.map(EmailOtpRepository.Challenge::verifier).orElseGet(() -> new byte[32]));
			long retry = email;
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
	private record Reservation(OtpEmailSender.Message message, long retryAfter) { }
	private record Outcome<T>(T value, long retryAfter, boolean valid) { }
}
