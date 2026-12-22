package com.overload.overload_server.auth.email;

import com.overload.overload_server.auth.identity.IdentityChangeAuthorization;
import com.overload.overload_server.observability.OperationalLog;
import org.slf4j.event.Level;
import com.overload.overload_server.security.ReauthenticationSessionRepository.EmailProofRequired;
import com.overload.overload_server.security.SessionReauthentication;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.UUID;

@Service
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
class RepresentativeEmailChange {
	private final OtpChallenges challenges;
    private final org.springframework.jdbc.core.JdbcTemplate jdbc;
	private final ReauthenticationEmails contacts;
	private final IdentityChangeAuthorization authorization;
	private final SessionReauthentication sessions;
	private final EmailProtection protection;
	private final OtpClientAddress address;
	private final OtpEmailSender sender;
	private final TransactionTemplate transaction;

	RepresentativeEmailChange(EmailOtpService otp, ReauthenticationEmails contacts, IdentityChangeAuthorization authorization,
			SessionReauthentication sessions, EmailProtection protection, OtpClientAddress address, OtpEmailSender sender,
			PlatformTransactionManager manager, org.springframework.jdbc.core.JdbcTemplate jdbc) {
        this.jdbc = jdbc;
		this.challenges = otp.challenges();
		this.contacts = contacts;
		this.authorization = authorization;
		this.sessions = sessions;
		this.protection = protection;
		this.address = address;
		this.sender = sender;
		this.transaction = new TransactionTemplate(manager);
	}

	EmailOtpService.LoginChallenge request(UUID owner, String input, HttpServletRequest request) {
		var email = EmailOtpService.normalizeEmail(input);
		var snapshot = sessions.capture(request, owner);
		var contact = currentContact(owner);
		var lookup = protection.lookup(email);
		var context = context(snapshot, contact, lookup);
		return new EmailOtpService.LoginChallenge(challenges.request(context, AuthEmailRequest.from(request, address.resolve(request)), () -> validate(snapshot, contact, lookup), () -> email));
	}

	void verify(UUID owner, String input, UUID challengeId, String code, HttpServletRequest request, HttpServletResponse response) {
		var email = EmailOtpService.normalizeEmail(input);
		var snapshot = sessions.capture(request, owner);
		var contact = currentContact(owner);
		var lookup = protection.lookup(email);
		var context = context(snapshot, contact, lookup);
		var requestDetails = AuthEmailRequest.from(request, address.resolve(request));
		var rotation = challenges.consume(context, challengeId, code, requestDetails.ip(),
				() -> {
                    jdbc.queryForObject("SELECT generation FROM account_login_boundary WHERE singleton FOR UPDATE", Long.class);
                    validate(snapshot, contact, lookup);
                }, (now, ignored) -> {
					// The owner and source session are still locked; check the old proof immediately before replacing it.
					var oldProof = authorization.validateRecentEmailOwnership(snapshot).proof();
					jdbc.update("UPDATE account_login_boundary SET generation=generation+1 WHERE singleton");
					var updated = contacts.replace(owner, contact, email, lookup, now);
					var rotated = sessions.rotateWithEmailProof(snapshot, com.overload.overload_server.security.EmailOwnershipProof.verified(
							updated, lookup, now, com.overload.overload_server.security.EmailOwnershipProof.Source.CONTACT_CHANGE));
					sessions.validateRotation(rotated);
					contacts.checkChangeAtCommit(oldProof.verifiedAt(), rotated, sessions);
					return rotated;
				});
		try {
			sessions.complete(request, response, rotation);
		} finally {
			notifyPreviousAddress(contact, email, rotation, requestDetails);
		}
	}

	private void notifyPreviousAddress(ReauthenticationEmails.Contact previous, String email,
			SessionReauthentication.Rotation rotation, AuthEmailRequest request) {
		try {
			if (!sender.ready()) return;
			var recipient = protection.decrypt(previous.ciphertext(), previous.lookup());
			var proof = rotation.emailProof();
			sender.sendContactChanged(new OtpEmailSender.ContactChanged(proof.contactId(), recipient,
					previous.maskedEmail(), ReauthenticationEmails.mask(email), proof.verifiedAt(), request));
		} catch (RuntimeException failure) {
			// The change has committed. Mail failure does not alter its result or disclose recipient data.
			OperationalLog.failure("auth-email", "auth.email.contact_change_notice_failed",
					"NOTICE_UNAVAILABLE", null, Level.WARN);
		}
	}

	void cancel(UUID owner, HttpServletRequest request) {
		var snapshot = sessions.capture(request, owner);
		transaction.executeWithoutResult(status -> {
			contacts.lockUser(owner);
			sessions.validate(snapshot);
			var contact = currentContact(owner);
			contacts.cancelChange(owner, ReauthenticationEmails.binding(snapshot, contact.proofId()));
		});
	}

	private OtpChallenges.Context context(SessionReauthentication.Snapshot snapshot, ReauthenticationEmails.Contact contact, String lookup) {
		return challenges.context(OtpPurpose.CONTACT_CHANGE, lookup, ReauthenticationEmails.binding(snapshot, contact.proofId()),
				snapshot.userId(), null, contact.id(), false);
	}

	private ReauthenticationEmails.Contact currentContact(UUID owner) {
		return contacts.contact(owner).orElseThrow(() -> new OtpFailure(409, "REAUTH_EMAIL_REQUIRED"));
	}

	private void validate(SessionReauthentication.Snapshot snapshot, ReauthenticationEmails.Contact expected, String lookup) {
		contacts.lockUser(snapshot.userId());
		var current = authorization.validateRecentEmailOwnership(snapshot).contact();
		if (!expected.proofId().equals(current.proofId())) throw new EmailProofRequired();
		if (lookup.equals(current.lookup())) throw new OtpFailure(409, "EMAIL_UNCHANGED");
        if (Boolean.TRUE.equals(jdbc.queryForObject(
                "SELECT EXISTS(SELECT FROM auth_identities WHERE provider='email' AND subject=?)",Boolean.class,lookup)))
            throw new OtpFailure(409, "EMAIL_UNAVAILABLE");
	}
}
