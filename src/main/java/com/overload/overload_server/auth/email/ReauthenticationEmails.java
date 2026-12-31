package com.overload.overload_server.auth.email;

import com.overload.overload_server.security.EmailOwnershipProof;
import com.overload.overload_server.security.SessionPolicy;
import com.overload.overload_server.security.SessionReauthentication;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/** Ownership evidence is tied to the sole email credential and its current proof version. */
public class ReauthenticationEmails {
	private final JdbcTemplate jdbc;
	private final TransactionTemplate transaction;
	private final Clock clock;
	private final LocalCatalogLogin local;
	private final EmailProtection protection;
	public ReauthenticationEmails(JdbcTemplate jdbc, PlatformTransactionManager manager, Clock clock, LocalCatalogLogin local,
			EmailProtection protection) {
		this.jdbc=jdbc; this.transaction=new TransactionTemplate(manager); this.clock=clock;
		this.local = local;
		this.protection = protection;
	}
	public void lockUser(UUID user) {
		if (!TransactionSynchronizationManager.isActualTransactionActive()) { throw new IllegalStateException("Contact mutation requires a transaction"); }
		if (jdbc.queryForList("SELECT id FROM users WHERE id=? FOR UPDATE", UUID.class,user).isEmpty()) {
			throw new SessionReauthentication.SessionChanged();
		}
	}
	public Optional<Contact> contact(UUID user) {
		return jdbc.query("""
				SELECT id,COALESCE(proof_id,id),subject,email_ciphertext,masked_email,COALESCE(verified_at,created_at),local_test
				FROM auth_identities WHERE user_id=? AND provider='email'
				""", (row,index)->new Contact(row.getObject(1,UUID.class),row.getObject(2,UUID.class),row.getString(3),row.getBytes(4),
				row.getString(5) != null ? row.getString(5) : mask(protection.decrypt(row.getBytes(4),row.getString(3))),
                row.getTimestamp(6).toInstant(),row.getBoolean(7)),user).stream()
				.filter(contact -> !contact.localTest() || local.allowsProof(user, contact.lookup(), protection)).findFirst();
	}
	Contact verifiedEmailLogin(UUID user, String email) {
        return contact(user).filter(current -> protection.lookup(email).equals(current.lookup()))
                .orElseThrow(SessionReauthentication.SessionChanged::new);
    }

	public Map<String,Object> status(SessionReauthentication.Snapshot snapshot, Object evidence) {
		var contact = contact(snapshot.userId());
		if (contact.isPresent()) {
			var verified = contact.get();
			Map<String,Object> result = new java.util.HashMap<>(Map.of(
                    "status", "VERIFIED", "maskedEmail", verified.maskedEmail()));
			var now = clock.instant();
			if (evidence instanceof EmailOwnershipProof proof
					&& proof.matchesContact(snapshot.userId(), snapshot.sessionId(), verified.proofId(), verified.lookup(), now)) {
				result.put("emailProof", Map.of("verifiedAt", proof.verifiedAt(), "checkedAt", now,
						"expiresAt", proof.verifiedAt().plus(SessionPolicy.RECENT_REAUTHENTICATION),
						"valid", proof.matches(snapshot.userId(), snapshot.sessionId(), verified.proofId(), verified.lookup(), now)));
			}
			return result;
		}
		throw new SessionReauthentication.SessionChanged();
	}

	UUID replace(UUID owner, Contact expected, String email, String lookup, Instant now) {
		var proofId = UUID.randomUUID();
		try {
			if (jdbc.update("""
					UPDATE auth_identities SET proof_id=?,subject=?,email_ciphertext=?,masked_email=?,verified_at=?,
                        login_generation=(SELECT generation FROM account_login_boundary WHERE singleton), local_test=false
					WHERE user_id=? AND id=? AND COALESCE(proof_id,id)=? AND provider='email'
					""", proofId, lookup, protection.encrypt(email, lookup), mask(email), Timestamp.from(now),
					owner, expected.id(), expected.proofId()) != 1) throw new SessionReauthentication.SessionChanged();
		} catch (org.springframework.dao.DuplicateKeyException conflict) {
			throw new OtpFailure(409, "EMAIL_UNAVAILABLE");
		}
		jdbc.update("""
				UPDATE email_otp_challenges SET state='REVOKED'
				WHERE reauth_user_id=? AND purpose IN ('REAUTH','CONTACT_CHANGE')
				AND state IN ('PENDING','ACTIVE')
				""", owner);
		return proofId;
	}

	void checkChangeAtCommit(Instant oldProofTime, SessionReauthentication.Rotation rotation, SessionReauthentication sessions) {
		TransactionSynchronizationManager.registerSynchronization(new org.springframework.transaction.support.TransactionSynchronization() {
			@Override public void beforeCommit(boolean readOnly) {
				if (oldProofTime.isBefore(clock.instant().minus(SessionPolicy.RECENT_REAUTHENTICATION))) {
					throw new com.overload.overload_server.security.ReauthenticationSessionRepository.EmailProofRequired();
				}
				sessions.validateRotation(rotation);
			}
		});
	}

	void cancelProof(UUID challenge, OtpChallenges.Context context, Runnable validate) {
		if (challenge == null) throw new OtpFailure(400, "INVALID_REQUEST");
		transaction.executeWithoutResult(status -> {
			validate.run();
			jdbc.update("""
					UPDATE email_otp_challenges SET state='REVOKED'
					WHERE id=? AND reauth_user_id=? AND binding_hash=? AND purpose='REAUTH' AND state IN ('PENDING','ACTIVE')
					""", challenge, context.userId(), context.bindingHash());
		});
	}

	void cancelChange(UUID owner, String bindingHash) {
		jdbc.update("""
				UPDATE email_otp_challenges SET state='REVOKED'
				WHERE reauth_user_id=? AND binding_hash=? AND purpose='CONTACT_CHANGE' AND state IN ('PENDING','ACTIVE')
				""", owner, bindingHash);
	}

	static String binding(SessionReauthentication.Snapshot snapshot,UUID reference) {
		var m=snapshot.metadata();
		return OtpCrypto.identifier("reauth-session",String.join("\n",snapshot.userId().toString(),reference.toString(),snapshot.sessionId(),m.loginStartedAt().toString(),m.absoluteExpiresAt().toString(),m.reauthenticatedAt().toString()));
	}
	public static String mask(String email) {
		int at = email.indexOf('@');
		int dot = email.lastIndexOf('.');
		String extension = dot > at + 1 && email.substring(dot + 1).matches("[A-Za-z0-9-]+") ? email.substring(dot) : "";
		return email.substring(0,email.offsetByCodePoints(0,1)) + "•••@"
				+ email.substring(at + 1,email.offsetByCodePoints(at + 1,1)) + "•••" + extension;
	}
	public record Contact(UUID id,UUID proofId,String lookup,byte[] ciphertext,String maskedEmail,Instant verifiedAt, boolean localTest){
		@Override public String toString(){return "ReauthenticationEmail[redacted]";}
	}

}
