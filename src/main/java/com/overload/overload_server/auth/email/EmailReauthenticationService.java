package com.overload.overload_server.auth.email;

import com.overload.overload_server.security.SessionReauthentication;
import com.overload.overload_server.security.EmailOwnershipProof;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.stereotype.Service;

import java.util.UUID;

@Service
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
public class EmailReauthenticationService {
	private final OtpChallenges challenges;
	private final SessionReauthentication sessions;
	private final ReauthenticationEmails contacts;
	private final EmailOtpService login;
	private final EmailProtection protection;
	private final OtpClientAddress clientAddress;

	public EmailReauthenticationService(EmailOtpService login, SessionReauthentication sessions,
			ReauthenticationEmails contacts, EmailProtection protection, OtpClientAddress clientAddress) {
		this.challenges = login.challenges(); this.sessions = sessions; this.contacts=contacts;
		this.login = login;
		this.protection = protection;
		this.clientAddress = clientAddress;
	}

	public EmailOtpService.LoginChallenge request(UUID user, HttpServletRequest request) {
		var snapshot = sessions.capture(request, user);
		var contact = contact(user);
		var fixedCode = fixedCode(contact, user, request);
		var context = context(snapshot, contact, fixedCode);
		return login.issue(context, AuthEmailRequest.from(request, clientAddress.resolve(request)), fixedCode, () -> validate(context, snapshot, request),
				() -> protection.decrypt(contact.ciphertext(), contact.lookup()));
	}

	public void cancel(UUID user, UUID challenge, HttpServletRequest request) {
		var snapshot = sessions.capture(request, user);
		var contact = contact(user);
		var context = context(snapshot, contact, fixedCode(contact, user, request));
		contacts.cancelProof(challenge, context, () -> validate(context, snapshot, request));
	}

	public void verify(UUID user, UUID challenge, String code, HttpServletRequest request, HttpServletResponse response) {
		var snapshot = sessions.capture(request, user);
		var contact = contact(user);
		var context = context(snapshot, contact, fixedCode(contact, user, request));
		var rotation = challenges.consume(context, challenge, code, clientAddress.resolve(request),
				() -> validate(context, snapshot, request), (now, ignored) -> {
					var source = context.localLogin() ? EmailOwnershipProof.Source.LOCAL_TEST : EmailOwnershipProof.Source.EMAIL_REAUTH;
					var updated = sessions.rotateWithEmailProof(snapshot,EmailOwnershipProof.verified(contact.proofId(),context.lookup(),now,source));
					sessions.validateRotation(updated);
					return updated;
				});
		sessions.complete(request, response, rotation);
	}

	private ReauthenticationEmails.Contact contact(UUID user) {
		return contacts.contact(user).orElseThrow(() -> new OtpFailure(409,"REAUTH_EMAIL_REQUIRED"));
	}

	private String fixedCode(ReauthenticationEmails.Contact contact, UUID user, HttpServletRequest request) {
		if (!contact.localTest()) return null;
		var fixedCode = login.contactCode(user, contact.lookup(), clientAddress.resolve(request));
		if (fixedCode == null) throw new OtpFailure(409, "REAUTH_EMAIL_REQUIRED");
		return fixedCode;
	}

	private OtpChallenges.Context context(SessionReauthentication.Snapshot snapshot, ReauthenticationEmails.Contact contact, String fixedCode) {
		var binding = ReauthenticationEmails.binding(snapshot, contact.proofId());
		if (fixedCode != null) binding = login.localBinding(binding, contact.id(), fixedCode);
		return challenges.context(OtpPurpose.REAUTH,contact.lookup(),binding,snapshot.userId(),null,contact.id(),fixedCode != null);
	}

	private void validate(OtpChallenges.Context context, SessionReauthentication.Snapshot snapshot, HttpServletRequest request) {
		contacts.lockUser(snapshot.userId());
		var contact=contacts.contact(snapshot.userId()).orElseThrow(()->new OtpFailure(409,"REAUTH_EMAIL_REQUIRED"));
		if(!context(snapshot, contact, fixedCode(contact, snapshot.userId(), request)).equals(context)){throw new SessionReauthentication.SessionChanged();}
		sessions.validate(snapshot);
	}

	public java.util.Map<String,Object> status(UUID user,HttpServletRequest request) {
		var snapshot = sessions.capture(request, user);
		return contacts.status(snapshot, request.getSession(false).getAttribute(EmailOwnershipProof.ATTRIBUTE));
	}
}
