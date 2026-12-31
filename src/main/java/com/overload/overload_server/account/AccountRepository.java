package com.overload.overload_server.account;

import com.overload.overload_server.security.SessionReauthentication.SessionChanged;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import com.overload.overload_server.deload.DeloadAnalysisRepository;
import com.overload.overload_server.auth.email.EmailProtection;

import java.util.Optional;
import java.util.UUID;

@Repository
class AccountRepository {

	private final JdbcTemplate jdbc;
	private final DeloadAnalysisRepository analysis;
	private final EmailProtection emails;

	AccountRepository(JdbcTemplate jdbc, DeloadAnalysisRepository analysis, EmailProtection emails) {
		this.jdbc = jdbc;
		this.analysis = analysis;
		this.emails = emails;
	}

	boolean hasEmailLogin(UUID owner, String lookup, long attemptGeneration) {
		return Boolean.TRUE.equals(jdbc.queryForObject("""
				SELECT EXISTS (SELECT FROM auth_identities
				WHERE user_id=? AND provider='email' AND issuer='overload:email' AND subject=? AND login_generation<=?
				AND EXISTS (SELECT FROM users WHERE id=auth_identities.user_id AND NOT recovery_auth_locked AND NOT suspended))
				""", Boolean.class, owner, lookup, attemptGeneration));
	}

	boolean isActiveOperator(UUID owner) {
        return Boolean.TRUE.equals(jdbc.queryForObject("""
            SELECT EXISTS (SELECT 1 FROM users WHERE id=? AND admin_role IN ('ADMIN','SUPER_ADMIN')
                AND NOT suspended AND NOT recovery_auth_locked)
            """,Boolean.class,owner));
    }

    long loginGeneration() {
		return jdbc.queryForObject("SELECT generation FROM account_login_boundary WHERE singleton", Long.class);
	}

	long lockLoginGeneration() {
		return jdbc.queryForObject("SELECT generation FROM account_login_boundary WHERE singleton FOR SHARE", Long.class);
	}

	void advanceLoginGeneration() {
		jdbc.update("UPDATE account_login_boundary SET generation = generation + 1 WHERE singleton");
	}

	Optional<Account> findByIdentity(VerifiedIdentity identity, Long attemptGeneration) {
		var subject = identity.provider() == VerifiedIdentity.Provider.EMAIL ? emails.lookup(identity.subject()) : identity.subject();
		var result=jdbc.query("""
				SELECT u.id, u.data_generation, u.nickname, u.recovery_auth_locked, u.suspended
				FROM users u JOIN auth_identities a ON a.user_id = u.id
				WHERE a.provider = ? AND a.issuer = ? AND a.subject = ?
				FOR UPDATE OF u
				""", (row, index) -> {
					if (row.getBoolean("recovery_auth_locked")) throw new AccountProvisioningService.LoginAttemptSuperseded();
					if (row.getBoolean("suspended")) throw new AccountProvisioningService.AccountSuspended(suspensionReason(row.getObject("id", UUID.class)));
					return new Account(row.getObject("id", UUID.class), row.getLong("data_generation"), row.getString("nickname"));
				},
				identity.provider().databaseValue(), identity.issuer(), subject).stream().findFirst();
		// A SELECT waiting for the user lock may have seen a credential deleted by unlink.
		// Re-read its ownership in this READ COMMITTED transaction after the lock was acquired.
		return result.flatMap(account -> jdbc.queryForList("""
				SELECT login_generation FROM auth_identities
				WHERE user_id = ? AND provider = ? AND issuer = ? AND subject = ? FOR SHARE
				""", Long.class, account.id(), identity.provider().databaseValue(), identity.issuer(), subject)
				.stream().findFirst().map(credentialGeneration -> {
					if (attemptGeneration != null && credentialGeneration > attemptGeneration) {
						throw new AccountProvisioningService.LoginAttemptSuperseded();
					}
					return account;
				}));
	}

	void recordSignupDocuments(UUID owner, SignupDocuments.Presented documents) {
		jdbc.update("""
				INSERT INTO account_signup_documents
				    (user_id, terms_version, terms_agreed_at, privacy_notice_version, privacy_notified_at)
				VALUES (?, ?, ?, ?, ?)
				""", owner, documents.versions().termsVersion(), java.sql.Timestamp.from(documents.presentedAt()),
				documents.versions().privacyNoticeVersion(), java.sql.Timestamp.from(documents.presentedAt()));
	}

	/** Internal categories and expired records are shown to the member as an operational restriction. */
	private String suspensionReason(UUID owner) {
		return jdbc.queryForList("""
				SELECT coalesce(reason, '') FROM admin_activity
				WHERE target_id = ? AND action = 'USER_STATUS' AND result = 'SUCCESS' AND after_value = 'SUSPENDED'
				ORDER BY occurred_at DESC LIMIT 1
				""", String.class, owner).stream()
				.filter(reason -> reason.equals("POLICY_VIOLATION") || reason.equals("USER_REQUEST"))
				.findFirst().orElse("OPERATIONS");
	}

	Account createUser(String nickname) {
		return createUser(UUID.randomUUID(), nickname);
	}

	Account createUser(UUID userId, String nickname) {
		return jdbc.queryForObject("""
				INSERT INTO users (id, nickname) VALUES (?, ?)
				RETURNING id, data_generation, nickname
				""", (row, index) -> new Account(row.getObject("id", UUID.class),
				row.getLong("data_generation"), row.getString("nickname")), userId, nickname);
	}

	boolean claimIdentity(Account account, VerifiedIdentity identity, long loginGeneration) {
		boolean email = identity.provider() == VerifiedIdentity.Provider.EMAIL;
		var subject = email ? emails.lookup(identity.subject()) : identity.subject();
		return jdbc.update("""
				INSERT INTO auth_identities (id, user_id, provider, issuer, subject, login_generation, email_ciphertext, masked_email, verified_at, local_test)
				VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
				ON CONFLICT DO NOTHING
				""", UUID.randomUUID(), account.id(), identity.provider().databaseValue(),
				identity.issuer(), subject, loginGeneration, email ? emails.encrypt(identity.subject(), subject) : null,
                email ? com.overload.overload_server.auth.email.ReauthenticationEmails.mask(identity.subject()) : null,
                email ? java.sql.Timestamp.from(java.time.Instant.now()) : null,
                email && InternalTestAccount.is(account.id())) == 1;
	}

	Optional<Long> lockWorkoutGeneration(UUID userId) {
		return jdbc.query("SELECT data_generation FROM users WHERE id = ? FOR UPDATE",
				(row, index) -> row.getLong(1), userId).stream().findFirst();
	}

	long advanceWorkoutGeneration(UUID userId, long generation) {
		return jdbc.queryForObject("""
				UPDATE users SET data_generation = data_generation + 1
				WHERE id = ? AND data_generation = ?
				RETURNING data_generation
				""", Long.class, userId, generation);
	}

	/** Starting values for a new account and for a full workout reset; saved values are never rewritten. */
	private static final String DEFAULT_REST = """
			[{"minReps": 1, "maxReps": 10, "seconds": 180}, {"minReps": 11, "maxReps": 12, "seconds": 150},
			 {"minReps": 13, "maxReps": 15, "seconds": 120}, {"minReps": 16, "maxReps": null, "seconds": 90}]
			""";

	void insertInitialWorkoutData(UUID userId, long generation) {
		jdbc.update("""
				INSERT INTO user_workout_settings (user_id, data_generation, rest_intervals) VALUES (?, ?, ?::jsonb)
				""", userId, generation, DEFAULT_REST);
		analysis.initializeWorkoutGeneration(userId, generation);
		var presetId = UUID.randomUUID();
		jdbc.update("""
				INSERT INTO weekly_schedule_presets (user_id, data_generation, id, display_order)
				VALUES (?, ?, ?, 1)
				""", userId, generation, presetId);
		jdbc.update("""
				INSERT INTO weekly_schedule_state (user_id, data_generation, active_preset_id)
				VALUES (?, ?, ?)
				""", userId, generation, presetId);
	}

	void deleteAccount(UUID owner) {
		jdbc.update("DELETE FROM google_identity_change_versions WHERE user_id = ?", owner);
		jdbc.update("DELETE FROM auth_identities WHERE user_id = ?", owner);
		// Principal ownership covers sessions without a device membership, including expired rows.
		jdbc.update("""
				DELETE FROM spring_session s WHERE s.principal_name = ? OR EXISTS (
				    SELECT 1 FROM auth_device_sessions d
				    WHERE d.user_id = ? AND d.spring_session_primary_id = s.primary_id
				)
				""", owner.toString(), owner);
		if (jdbc.update("DELETE FROM users WHERE id = ?", owner) != 1) {
			throw new SessionChanged();
		}
	}

}
