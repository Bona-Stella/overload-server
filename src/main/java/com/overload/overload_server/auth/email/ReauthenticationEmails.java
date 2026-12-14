package com.overload.overload_server.auth.email;

import com.overload.overload_server.account.AccountIdentityService;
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

/** A contact is not a login identity. Address equality never grants account ownership. */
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
				SELECT id,COALESCE(proof_id,id),email_lookup,email_ciphertext,masked_email,verified_at,verification_source
				FROM user_reauthentication_emails WHERE user_id=? AND status='VERIFIED'
				""", (row,index)->new Contact(row.getObject(1,UUID.class),row.getObject(2,UUID.class),row.getString(3),row.getBytes(4),
				row.getString(5),row.getTimestamp(6).toInstant(),"LOCAL_TEST".equals(row.getString(7))),user).stream()
				.filter(contact -> !contact.localTest() || local.allowsProof(user, contact.lookup(), protection)).findFirst();
	}
	void registerLocalContact(UUID user, String email, Instant at) {
		if (!local.allowsProof(user, email)) throw new SessionReauthentication.SessionChanged();
		transaction.executeWithoutResult(status -> {
			lockUser(user);
			var ownsIdentity = jdbc.queryForList("""
					SELECT id FROM auth_identities
					WHERE user_id=? AND provider='email' AND issuer='overload:email' AND subject=? FOR SHARE
					""", UUID.class, user, protection.lookup(email));
			if (ownsIdentity.isEmpty()) throw new SessionReauthentication.SessionChanged();
			insert(user, email, at, "LOCAL_TEST");
		});
	}
	Contact verifiedEmailLogin(UUID user, String email, Instant provedAt) {
		return transaction.execute(status->{
			lockUser(user);
			var owned=jdbc.queryForList("SELECT id FROM auth_identities WHERE user_id=? AND provider='email' AND issuer='overload:email' AND subject=? FOR SHARE",UUID.class,user,protection.lookup(email));
			if(owned.isEmpty()){throw new SessionReauthentication.SessionChanged();}
			insert(user,email,provedAt,"EMAIL_LOGIN_OTP");
			return contact(user).filter(contact -> !contact.localTest())
					.orElseThrow(()->new org.springframework.dao.DataAccessResourceFailureException("Verified contact could not be persisted"));
		});
	}
	private void insert(UUID user,String email,Instant at,String source) {
		var lookup = protection.lookup(email);
		insert(user, lookup, protection.encrypt(email, lookup), mask(email), at, source);
	}
	private void insert(UUID user,String lookup,byte[] ciphertext,String masked,Instant at,String source) {
		// Only first registration. A later login or Google email change cannot replace an existing contact.
		jdbc.update("""
				INSERT INTO user_reauthentication_emails(user_id,id,email_lookup,email_ciphertext,masked_email,verified_at,verification_source)
				VALUES (?,?,?,?,?,?,?) ON CONFLICT (user_id) DO NOTHING
				""",user,UUID.randomUUID(),lookup,ciphertext,masked,Timestamp.from(at),source);
	}
	public void googleCandidate(SessionReauthentication.Snapshot snapshot, AccountIdentityService.GoogleIdentity identity, String verifiedEmail) {
		lockUser(snapshot.userId());
		if(contact(snapshot.userId()).isPresent()){throw new OtpFailure(409,"REAUTH_EMAIL_ALREADY_VERIFIED");}
		var id=UUID.randomUUID(); var now=clock.instant();
		jdbc.update("UPDATE reauth_email_candidates SET expires_at=LEAST(expires_at,?) WHERE user_id=? AND consumed_at IS NULL",Timestamp.from(now),snapshot.userId());
		var lookup = protection.lookup(verifiedEmail);
		jdbc.update("""
				INSERT INTO reauth_email_candidates(id,user_id,google_identity_id,google_subject,email_lookup,email_ciphertext,masked_email,binding_hash,expires_at)
				VALUES (?,?,?,?,?,?,?,?,?)
				""",id,snapshot.userId(),identity.id(),identity.subject(),lookup,protection.encrypt(verifiedEmail, lookup),
				mask(verifiedEmail),binding(snapshot,id),Timestamp.from(now.plusSeconds(300)));
	}
	Candidate candidate(SessionReauthentication.Snapshot snapshot,UUID id) {
		if(id==null){throw new OtpFailure(400,"INVALID_REQUEST");}
		var rows=jdbc.query("""
				SELECT id,google_identity_id,email_lookup,email_ciphertext,masked_email,binding_hash,expires_at,consumed_at,google_subject
				FROM reauth_email_candidates WHERE user_id=? AND id=? AND google_identity_id IS NOT NULL
				""",(row,index)->new Candidate(row.getObject(1,UUID.class),row.getObject(2,UUID.class),row.getString(3),
				row.getBytes(4),row.getString(5),row.getString(6),row.getTimestamp(7).toInstant(),row.getTimestamp(8)==null,
				row.getString(9)),snapshot.userId(),id);
		var value=rows.stream().findFirst().orElseThrow(()->new OtpFailure(401,"OTP_INVALID"));
		if(!value.pending()||!clock.instant().isBefore(value.expiresAt())||!binding(snapshot,id).equals(value.binding())){throw new OtpFailure(401,"OTP_INVALID");}
		return value;
	}
	void registerCandidate(SessionReauthentication.Snapshot snapshot, Candidate candidate, Instant at) {
		lockUser(snapshot.userId());
		if(contact(snapshot.userId()).isPresent()){throw new OtpFailure(409,"REAUTH_EMAIL_ALREADY_VERIFIED");}
		var current = candidate(snapshot,candidate.id());
		insert(snapshot.userId(),current.lookup(),current.ciphertext(),current.maskedEmail(),at,"GOOGLE_EMAIL_OTP");
		var saved=contact(snapshot.userId()).orElseThrow(()->new org.springframework.dao.DataAccessResourceFailureException("Verified contact could not be persisted"));
		if(!saved.lookup().equals(current.lookup())){throw new SessionReauthentication.SessionChanged();}
		if(jdbc.update("UPDATE reauth_email_candidates SET consumed_at=? WHERE user_id=? AND id=? AND consumed_at IS NULL",
				Timestamp.from(at),snapshot.userId(),candidate.id())!=1){throw new SessionReauthentication.SessionChanged();}
	}
	void reservedCandidate(SessionReauthentication.Snapshot snapshot,UUID candidate,Instant issuedAt){
		if(jdbc.update("UPDATE reauth_email_candidates SET expires_at=GREATEST(expires_at,?) WHERE user_id=? AND id=? AND consumed_at IS NULL",
				Timestamp.from(issuedAt.plusSeconds(300)),snapshot.userId(),candidate)!=1){throw new SessionReauthentication.SessionChanged();}
	}
	public Map<String,Object> status(SessionReauthentication.Snapshot snapshot, Object evidence, boolean emailAvailable) {
		var contact = contact(snapshot.userId());
		if (contact.isPresent()) {
			var verified = contact.get();
			var linked = jdbc.queryForObject("""
					SELECT EXISTS (SELECT FROM auth_identities
					    WHERE user_id = ? AND provider = 'email' AND issuer = 'overload:email' AND subject = ?)
					""", Boolean.class, snapshot.userId(), verified.lookup());
			Map<String, Object> result = new java.util.HashMap<>(Map.of("status", "VERIFIED",
					"maskedEmail", verified.maskedEmail(), "emailLoginLinked", linked));
			var logins = jdbc.query("""
					SELECT id,subject,email_ciphertext FROM auth_identities
					WHERE user_id=? AND provider='email' AND issuer='overload:email' LIMIT 2
					""", (row,index) -> new EmailLogin(row.getObject(1, UUID.class), row.getString(2), row.getBytes(3)),
					snapshot.userId());
			if (logins.size() == 1) {
				var login = logins.getFirst();
				boolean sameAddress = login.lookup().equals(verified.lookup());
				var masked = sameAddress ? verified.maskedEmail() : mask(protection.decrypt(login.ciphertext(), login.lookup()));
				result.put("emailLogin", Map.of("identityId", login.id(), "maskedEmail", masked,
						"canReplace", !sameAddress && emailAvailable, "contactVersion", verified.proofId()));
			}
			var now = clock.instant();
			if (evidence instanceof EmailOwnershipProof proof
					&& proof.matchesContact(snapshot.userId(), snapshot.sessionId(), verified.proofId(), verified.lookup(), now)) {
				result.put("emailProof", Map.of("verifiedAt", proof.verifiedAt(), "checkedAt", now,
						"expiresAt", proof.verifiedAt().plus(SessionPolicy.RECENT_REAUTHENTICATION),
						"valid", proof.matches(snapshot.userId(), snapshot.sessionId(), verified.proofId(), verified.lookup(), now)));
			}
			return result;
		}
		var candidates=jdbc.queryForList("SELECT id FROM reauth_email_candidates WHERE user_id=? AND consumed_at IS NULL AND expires_at>? ORDER BY expires_at DESC",UUID.class,snapshot.userId(),Timestamp.from(clock.instant()));
		for(var id:candidates){try{var candidate=candidate(snapshot,id);return Map.of("status","REQUIRED","candidate",Map.of("id",id,"maskedEmail",candidate.maskedEmail()));}catch(OtpFailure ignored){/* Other session's candidate is never disclosed. */}}
		return Map.of("status","REQUIRED");
	}
	public void cancel(UUID user) { transaction.executeWithoutResult(status->{lockUser(user);jdbc.update("UPDATE reauth_email_candidates SET expires_at=LEAST(expires_at,?) WHERE user_id=? AND consumed_at IS NULL",Timestamp.from(clock.instant()),user);}); }
	int deleteFinishedCandidates(Instant now) {
		return jdbc.update("""
				WITH finished AS (
				    SELECT c.id FROM reauth_email_candidates c JOIN users u ON u.id = c.user_id
				    WHERE c.expires_at <= ? OR c.consumed_at <= ? OR c.invalidated_at <= ?
				    FOR UPDATE OF u, c SKIP LOCKED
				)
				DELETE FROM reauth_email_candidates c USING finished f WHERE c.id = f.id
				""", Timestamp.from(now), Timestamp.from(now), Timestamp.from(now));
	}
	UUID replace(UUID owner, Contact expected, String email, String lookup, Instant now) {
		var proofId = UUID.randomUUID();
		if (jdbc.update("""
				UPDATE user_reauthentication_emails
				SET proof_id=?,email_lookup=?,email_ciphertext=?,masked_email=?,verified_at=?,verification_source='CONTACT_CHANGE_OTP'
				WHERE user_id=? AND id=? AND COALESCE(proof_id,id)=?
				""", proofId, lookup, protection.encrypt(email, lookup), mask(email), Timestamp.from(now),
				owner, expected.id(), expected.proofId()) != 1) {
			throw new SessionReauthentication.SessionChanged();
		}
		jdbc.update("""
				UPDATE email_otp_challenges SET state='REVOKED'
				WHERE reauth_user_id=? AND purpose IN ('REAUTH','CONTACT_ENROLL','CONTACT_CHANGE')
				AND state IN ('PENDING','ACTIVE')
				""", owner);
		jdbc.update("""
				UPDATE reauth_email_candidates SET expires_at=LEAST(expires_at,?)
				WHERE user_id=? AND consumed_at IS NULL
				""", Timestamp.from(now), owner);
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
	static String mask(String email) {
		int at = email.indexOf('@');
		int dot = email.lastIndexOf('.');
		String extension = dot > at + 1 && email.substring(dot + 1).matches("[A-Za-z0-9-]+") ? email.substring(dot) : "";
		return email.substring(0,email.offsetByCodePoints(0,1)) + "•••@"
				+ email.substring(at + 1,email.offsetByCodePoints(at + 1,1)) + "•••" + extension;
	}
	public record Contact(UUID id,UUID proofId,String lookup,byte[] ciphertext,String maskedEmail,Instant verifiedAt, boolean localTest){
		@Override public String toString(){return "ReauthenticationEmail[redacted]";}
	}
	private record EmailLogin(UUID id, String lookup, byte[] ciphertext) { }
	record Candidate(UUID id,UUID identity,String lookup,byte[] ciphertext,String maskedEmail,String binding,Instant expiresAt,boolean pending,String subject){
		@Override public String toString(){return "ReauthenticationEmailCandidate[redacted]";}
	}
}
