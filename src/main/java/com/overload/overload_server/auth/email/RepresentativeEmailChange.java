package com.overload.overload_server.auth.email;

import com.overload.overload_server.auth.identity.IdentityChangeAuthorization;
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
	private final ReauthenticationEmails contacts;
	private final IdentityChangeAuthorization authorization;
	private final SessionReauthentication sessions;
	private final EmailProtection protection;
	private final OtpClientAddress address;
	private final TransactionTemplate transaction;

	RepresentativeEmailChange(EmailOtpService otp, ReauthenticationEmails contacts, IdentityChangeAuthorization authorization,
			SessionReauthentication sessions, EmailProtection protection, OtpClientAddress address,
			PlatformTransactionManager manager) {
		this.challenges = otp.challenges();
		this.contacts = contacts;
		this.authorization = authorization;
		this.sessions = sessions;
		this.protection = protection;
		this.address = address;
		this.transaction = new TransactionTemplate(manager);
	}

	UUID request(UUID owner, String input, HttpServletRequest request) {
		var email = EmailOtpService.normalizeEmail(input);
		var snapshot = sessions.capture(request, owner);
		var contact = currentContact(owner);
		var lookup = protection.lookup(email);
		var context = context(snapshot, contact, lookup);
		return challenges.request(context, address.resolve(request), () -> validate(snapshot, contact, lookup), () -> email);
	}

	void verify(UUID owner, String input, UUID challengeId, String code, HttpServletRequest request, HttpServletResponse response) {
		var email = EmailOtpService.normalizeEmail(input);
		var snapshot = sessions.capture(request, owner);
		var contact = currentContact(owner);
		var lookup = protection.lookup(email);
		var context = context(snapshot, contact, lookup);
		var rotation = challenges.consume(context, challengeId, code, address.resolve(request),
				() -> validate(snapshot, contact, lookup), (now, ignored) -> {
					// The owner and source session are still locked; check the old proof immediately before replacing it.
					var oldProof = authorization.validateRecentEmailOwnership(snapshot).proof();
					var updated = contacts.replace(owner, contact, email, lookup, now);
					var rotated = sessions.rotateWithEmailProof(snapshot, com.overload.overload_server.security.EmailOwnershipProof.verified(
							updated, lookup, now, com.overload.overload_server.security.EmailOwnershipProof.Source.CONTACT_CHANGE));
					sessions.validateRotation(rotated);
					contacts.checkChangeAtCommit(oldProof.verifiedAt(), rotated, sessions);
					return rotated;
				});
		sessions.complete(request, response, rotation);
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
	}
}
