package com.overload.overload_server.auth.email;

import com.overload.overload_server.account.SignupDocuments;

import com.overload.overload_server.account.Account;
import com.overload.overload_server.account.AccountProvisioningService;
import com.overload.overload_server.account.AccountTiers;
import com.overload.overload_server.account.InternalTestAccount;
import com.overload.overload_server.account.PublicDemoAccount;
import com.overload.overload_server.account.VerifiedIdentity;
import com.overload.overload_server.security.EmailOwnershipProof;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;

import java.time.Clock;
import java.util.HexFormat;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;

public class EmailOtpService {
	private final OtpChallenges challenges;
	private final AccountProvisioningService accounts;
	private final ReauthenticationEmails contacts;
	private final LocalCatalogLogin localLogin;
	private final OtpCrypto crypto;
	private final EmailProtection protection;
    private final JdbcTemplate jdbc;

	EmailOtpService(JdbcTemplate jdbc, PlatformTransactionManager manager, OtpCrypto crypto, OtpEmailSender sender,
			AccountProvisioningService accounts, Clock clock, EmailProtection protection) {
		this(jdbc, manager, crypto, sender, accounts, clock, LocalCatalogLogin.disabled(), protection);
	}

	EmailOtpService(JdbcTemplate jdbc, PlatformTransactionManager manager, OtpCrypto crypto, OtpEmailSender sender,
			AccountProvisioningService accounts, Clock clock, LocalCatalogLogin localLogin, EmailProtection protection) {
		this.challenges = new OtpChallenges(jdbc, manager, crypto, sender, clock, accounts::lockLoginGeneration, protection);
		this.accounts = accounts;
		this.contacts = new ReauthenticationEmails(jdbc, manager, clock, localLogin, protection);
		this.localLogin = localLogin;
		this.crypto = crypto;
		this.protection = protection;
        this.jdbc = jdbc;
	}

	Optional<UUID> activeOperator(String inputEmail) {
		return jdbc.queryForList("""
				SELECT u.id FROM auth_identities a JOIN users u ON u.id=a.user_id
				WHERE a.provider='email' AND a.issuer='overload:email' AND a.subject=?
				  AND u.admin_role IN ('ADMIN','SUPER_ADMIN') AND NOT u.suspended AND NOT u.recovery_auth_locked
				""", UUID.class, protection.lookup(normalizeEmail(inputEmail))).stream().findFirst();
	}

	/** Every address receives the same answer and limits, so the response never reveals who operates the service. */
	LoginChallenge requestAdminLogin(String inputEmail, AuthEmailRequest request, String browserNonce) {
		if (activeOperator(inputEmail).isPresent()) return requestLogin(inputEmail, request, browserNonce);
		return issue(login(normalizeEmail(inputEmail), browserNonce, null), request, null, () -> { }, () -> null);
	}

	/** Spends the ordinary verification limits. Even a guessed code cannot sign in an address without operator access. */
	OtpFailure rejectAdminLogin(String inputEmail, UUID issuanceId, String code, String remoteIp, String browserNonce, String sessionId) {
		challenges.consume(login(normalizeEmail(inputEmail), browserNonce, null), issuanceId, code, remoteIp,
				() -> challenges.lockLoginSession(sessionId), LoginProof::new);
		challenges.releaseLogin(issuanceId);
		return new OtpFailure(401, "OTP_INVALID");
	}

    public UUID request(String inputEmail, String remoteIp, String browserNonce) {
		return requestLogin(inputEmail, new AuthEmailRequest(remoteIp, null), browserNonce).challengeId();
	}

	LoginChallenge requestLogin(String inputEmail, AuthEmailRequest request, String browserNonce) {
		var email = normalizeEmail(inputEmail);
		var fixedCode = fixedOtpCode(email, request.ip());
		var context = login(email, browserNonce, fixedCode);
		return issue(context, request, fixedCode, () -> { }, () -> email);
	}

	LoginChallenge issue(OtpChallenges.Context context, AuthEmailRequest request, String fixedCode, Runnable validate, Supplier<String> recipient) {
		if (fixedCode != null) {
			return new LoginChallenge(challenges.requestLocal(context, fixedCode, validate, now -> { }), true, null);
		}
		return new LoginChallenge(challenges.request(context, request, validate, recipient));
	}

	record LoginChallenge(UUID challengeId, boolean localCode, OtpRequestWait requestWait) {
		LoginChallenge(OtpChallenges.Issued issued) { this(issued.id(), false, issued.requestWait()); }

		java.util.Map<String, Object> response() {
			var result = new java.util.HashMap<String, Object>(java.util.Map.of("status", "ACCEPTED", "challengeId", challengeId));
			if (localCode) result.put("localCode", true);
			if (requestWait != null) result.put("requestWait", requestWait);
			return result;
		}
	}

	public Account verify(String inputEmail, UUID issuanceId, String code, String remoteIp, String browserNonce) {
		return verifyLogin(inputEmail, issuanceId, code, remoteIp, browserNonce).account();
	}

	VerifiedLogin verifyLogin(String inputEmail, UUID issuanceId, String code, String remoteIp, String browserNonce) {
		return verifyLogin(inputEmail, issuanceId, code, remoteIp, browserNonce, () -> { }, null);
	}

	VerifiedLogin verifyLogin(String inputEmail, UUID issuanceId, String code, String remoteIp, String browserNonce, String sessionId, SignupDocuments.Presented documents) {
		return verifyLogin(inputEmail, issuanceId, code, remoteIp, browserNonce, () -> challenges.lockLoginSession(sessionId), documents);
	}

	VerifiedLogin verifyLogin(String inputEmail, UUID issuanceId, String code, String remoteIp, String browserNonce,
			Runnable validateBrowser, SignupDocuments.Presented documents) {
		var email = normalizeEmail(inputEmail);
		var fixedCode = fixedOtpCode(email, remoteIp);
		var context = login(email, browserNonce, fixedCode);
		var browserClaim = OtpCrypto.identifier("browser", browserNonce);
		var proofOfLogin = challenges.consume(context, issuanceId, code, remoteIp, validateBrowser, LoginProof::new, browserClaim);
		try {
			var identity = VerifiedIdentity.email(email);
			if (fixedCode != null) {
				var account = accounts.confirmExistingLogin(identity, proofOfLogin.generation(), localLogin.owner());
				contacts.verifiedEmailLogin(account.id(), email);
				return new VerifiedLogin(account, null, context.lookup(), proofOfLogin.generation());
			}
			var account = accounts.provisionForLogin(identity, proofOfLogin.generation(), documents);
			var provedAt = proofOfLogin.at();
			var contact=contacts.verifiedEmailLogin(account.id(),email);
			var proof=contact.lookup().equals(context.lookup())
					? EmailOwnershipProof.verified(contact.proofId(),contact.lookup(),provedAt,EmailOwnershipProof.Source.EMAIL_LOGIN) : null;
			return new VerifiedLogin(account, proof, context.lookup(), proofOfLogin.generation());
		}
		catch (AccountProvisioningService.SignupDocumentsRequired missing) {
			challenges.releaseLogin(issuanceId);
			throw new OtpFailure(409, "SIGNUP_DOCUMENTS_REQUIRED");
		}
		catch (AccountProvisioningService.AccountSuspended suspended) {
			challenges.releaseLogin(issuanceId);
			throw new OtpFailure(suspended);
		}
		catch (AccountProvisioningService.LoginAttemptSuperseded superseded) {
			challenges.releaseLogin(issuanceId);
			throw new OtpFailure(401, "OTP_INVALID");
		}
		catch (RuntimeException exception) { challenges.releaseLogin(issuanceId); throw exception; }
	}
	long authorizePublicDemo(String inputEmail, String remoteIp, boolean fromTrustedProxy) {
		if (!PublicDemoAccount.EMAIL.equals(normalizeEmail(inputEmail))) throw new OtpFailure(403, "ACCESS_DENIED");
		if (!localLogin.supportsPublicDemo(remoteIp, fromTrustedProxy)) throw new OtpFailure(503, "PUBLIC_DEMO_UNAVAILABLE");
		challenges.limitPublicDemoLogin(remoteIp, protection.lookup(PublicDemoAccount.EMAIL));
		long generation = accounts.loginGeneration();
		try {
			var demo = accounts.confirmExistingLogin(VerifiedIdentity.email(PublicDemoAccount.EMAIL), generation, PublicDemoAccount.ID);
			if (!PublicDemoAccount.is(demo.id()) || !AccountTiers.isTest(demo.id())) throw new OtpFailure(503, "PUBLIC_DEMO_UNAVAILABLE");
		} catch (AccountProvisioningService.LoginAttemptSuperseded changed) {
			throw new OtpFailure(503, "PUBLIC_DEMO_UNAVAILABLE");
		}
		return generation;
	}

	void requireCurrentPublicDemo(long loginGeneration) {
		if (!localLogin.demoReady()) throw new IllegalStateException("Public demo replay is unavailable");
		accounts.requireCurrentEmailLogin(PublicDemoAccount.ID, protection.lookup(PublicDemoAccount.EMAIL), loginGeneration);
	}

	private String fixedOtpCode(String email, String remoteIp) {
		var code = localLogin.codeFor(email, remoteIp);
		if (PublicDemoAccount.EMAIL.equals(email) || InternalTestAccount.EMAIL.equals(email) && code == null) {
			throw new OtpFailure(503, "EMAIL_LOGIN_UNAVAILABLE");
		}
		return code;
	}

	private record LoginProof(java.time.Instant at, long generation) { }

	void requireCurrentLogin(VerifiedLogin login) {
		accounts.requireCurrentEmailLogin(login.account().id(), login.lookup(), login.generation());
	}

	record VerifiedLogin(Account account, EmailOwnershipProof.Verification proof, String lookup, long generation) {
		@Override public String toString(){return "VerifiedEmailLogin[redacted]";}
	}

	OtpChallenges challenges() { return challenges; }
	String contactCode(UUID owner, String lookup, String remoteIp) {
		return localLogin.codeFor(owner, lookup, remoteIp, protection);
	}

	String localBinding(String ordinaryBinding, UUID reference, String code) {
		return HexFormat.of().formatHex(crypto.verifier("local-catalog:" + ordinaryBinding, reference, code));
	}
	public boolean available(){return challenges.ready();}
	private OtpChallenges.Context login(String email, String nonce, String fixedCode) {
		// Separate the challenge from ordinary email proof, including after a code change.
		var binding = fixedCode == null ? OtpCrypto.identifier("browser", nonce)
				: HexFormat.of().formatHex(crypto.verifier("local-catalog-browser", UUID.fromString(nonce), fixedCode));
		return challenges.context(OtpPurpose.LOGIN, protection.lookup(email), binding, null, null, null, fixedCode != null);
	}

	static String normalizeEmail(String email) {
		try {
			if (email == null || email.length() > 254) { throw new IllegalArgumentException(); }
			return VerifiedIdentity.email(email).subject();
		} catch (IllegalArgumentException exception) { throw new OtpFailure(400, "INVALID_REQUEST"); }
	}
}
