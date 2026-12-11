package com.overload.overload_server.auth.email;

import com.overload.overload_server.account.Account;
import com.overload.overload_server.account.AccountProvisioningService;
import com.overload.overload_server.account.PublicDemoAccount;
import com.overload.overload_server.account.VerifiedIdentity;
import com.overload.overload_server.security.EmailOwnershipProof;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;

import java.time.Clock;
import java.util.HexFormat;
import java.util.UUID;

public class EmailOtpService {
	private final OtpChallenges challenges;
	private final AccountProvisioningService accounts;
	private final ReauthenticationEmails contacts;
	private final LocalCatalogLogin localLogin;
	private final OtpCrypto crypto;

	EmailOtpService(JdbcTemplate jdbc, PlatformTransactionManager manager, OtpCrypto crypto, OtpEmailSender sender,
			AccountProvisioningService accounts, Clock clock) {
		this(jdbc, manager, crypto, sender, accounts, clock, LocalCatalogLogin.disabled());
	}

	EmailOtpService(JdbcTemplate jdbc, PlatformTransactionManager manager, OtpCrypto crypto, OtpEmailSender sender,
			AccountProvisioningService accounts, Clock clock, LocalCatalogLogin localLogin) {
		this.challenges = new OtpChallenges(jdbc, manager, crypto, sender, clock, accounts::lockLoginGeneration); this.accounts = accounts;
		this.contacts = new ReauthenticationEmails(jdbc, manager, clock, localLogin);
		this.localLogin = localLogin;
		this.crypto = crypto;
	}

	public UUID request(String inputEmail, String remoteIp, String browserNonce) {
		return requestLogin(inputEmail, remoteIp, browserNonce).challengeId();
	}

	LoginChallenge requestLogin(String inputEmail, String remoteIp, String browserNonce) {
		var email = normalizeEmail(inputEmail);
		var fixedCode = localLogin.codeFor(email, remoteIp);
		var context = login(email, browserNonce, fixedCode);
		return issue(context, remoteIp, fixedCode, () -> { });
	}

	LoginChallenge issue(OtpChallenges.Context context, String remoteIp, String fixedCode, Runnable validate) {
		var id = fixedCode == null ? challenges.request(context, remoteIp, validate)
				: challenges.requestLocal(context, fixedCode, validate, now -> { });
		return new LoginChallenge(id, context.localLogin());
	}

	record LoginChallenge(UUID challengeId, boolean localCode) { }

	public Account verify(String inputEmail, UUID issuanceId, String code, String remoteIp, String browserNonce) {
		return verifyLogin(inputEmail, issuanceId, code, remoteIp, browserNonce).account();
	}

	VerifiedLogin verifyLogin(String inputEmail, UUID issuanceId, String code, String remoteIp, String browserNonce) {
		return verifyLogin(inputEmail, issuanceId, code, remoteIp, browserNonce, () -> { });
	}

	VerifiedLogin verifyLogin(String inputEmail, UUID issuanceId, String code, String remoteIp, String browserNonce, String sessionId) {
		return verifyLogin(inputEmail, issuanceId, code, remoteIp, browserNonce, () -> challenges.lockLoginSession(sessionId));
	}

	private VerifiedLogin verifyLogin(String inputEmail, UUID issuanceId, String code, String remoteIp, String browserNonce,
			Runnable validateBrowser) {
		var email = normalizeEmail(inputEmail);
		var fixedCode = localLogin.codeFor(email, remoteIp);
		var context = login(email, browserNonce, fixedCode);
		var browserClaim = OtpCrypto.identifier("browser", browserNonce);
		var proofOfLogin = challenges.consume(context, issuanceId, code, remoteIp, validateBrowser, LoginProof::new, browserClaim);
		try {
			var identity = VerifiedIdentity.email(context.email());
			if (fixedCode != null) {
				var account = accounts.confirmExistingLogin(identity, proofOfLogin.generation(), localLogin.owner(email));
				if (!PublicDemoAccount.is(account.id())) contacts.registerLocalContact(account.id(), context.email(), proofOfLogin.at());
				return new VerifiedLogin(account, null);
			}
			var account = accounts.provisionForLogin(identity, proofOfLogin.generation());
			var provedAt = proofOfLogin.at();
			var contact=contacts.verifiedEmailLogin(account.id(),context.email(),provedAt);
			var proof=contact.email().equals(context.email())
					? EmailOwnershipProof.verified(contact.id(),contact.email(),provedAt,EmailOwnershipProof.Source.EMAIL_LOGIN) : null;
			return new VerifiedLogin(account,proof);
		}
		catch (AccountProvisioningService.LoginAttemptSuperseded superseded) {
			challenges.releaseLogin(issuanceId);
			throw new OtpFailure(401, "OTP_INVALID");
		}
		catch (RuntimeException exception) { challenges.releaseLogin(issuanceId); throw exception; }
	}
	private record LoginProof(java.time.Instant at, long generation) { }

	record VerifiedLogin(Account account,EmailOwnershipProof.Verification proof) {
		@Override public String toString(){return "VerifiedEmailLogin[redacted]";}
	}

	OtpChallenges challenges() { return challenges; }
	String contactCode(UUID owner, String email, String remoteIp) {
		return localLogin.codeFor(owner, email, remoteIp);
	}

	String localBinding(String ordinaryBinding, UUID reference, String code) {
		return HexFormat.of().formatHex(crypto.verifier("local-catalog:" + ordinaryBinding, reference, code));
	}
	public boolean available(){return challenges.ready();}
	private OtpChallenges.Context login(String email, String nonce, String fixedCode) {
		// Separate the challenge from ordinary email proof, including after a code change.
		var binding = fixedCode == null ? OtpCrypto.identifier("browser", nonce)
				: HexFormat.of().formatHex(crypto.verifier("local-catalog-browser", UUID.fromString(nonce), fixedCode));
		return new OtpChallenges.Context(OtpPurpose.LOGIN, email, binding, null, null, null, fixedCode != null);
	}

	private static String normalizeEmail(String email) {
		try {
			if (email == null || email.length() > 254) { throw new IllegalArgumentException(); }
			return VerifiedIdentity.email(email).subject();
		} catch (IllegalArgumentException exception) { throw new OtpFailure(400, "INVALID_REQUEST"); }
	}
}
