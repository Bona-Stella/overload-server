package com.overload.overload_server.account;

import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.Objects;

/** Internal boundary: call only after authentication has verified the supplied identity. */
@Service
public class AccountProvisioningService {

	private final AccountRepository repository;
	private final TransactionTemplate transaction;

	AccountProvisioningService(AccountRepository repository, PlatformTransactionManager transactionManager) {
		this.repository = repository;
		this.transaction = new TransactionTemplate(transactionManager);
		this.transaction.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
		this.transaction.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
	}

	public long loginGeneration() {
		return repository.loginGeneration();
	}

	/** Takes the login boundary in an existing transaction, before owner or OTP locks. */
	public long lockLoginGeneration() {
		return repository.lockLoginGeneration();
	}

	/** Takes the exclusive login boundary before a credential replacement can lock its owner. */
	public long advanceLoginGeneration() {
		repository.advanceLoginGeneration();
		return repository.loginGeneration();
	}

	/** Called with the verified user's account lock in the session creation transaction. */
	public void requireCurrentEmailLogin(java.util.UUID owner, String lookup, long attemptGeneration) {
		if (!repository.hasEmailLogin(owner, lookup, attemptGeneration)) throw new LoginAttemptSuperseded();
	}

	public Account provision(VerifiedIdentity identity, String nickname) {
		return provisionVerified(identity, nickname, null, null);
	}

	public Account provisionForLogin(VerifiedIdentity identity, long loginGeneration, SignupDocuments.Presented documents) {
		Objects.requireNonNull(identity, "identity");
		// An existing credential can be confirmed under its owner's locks without waiting on other withdrawals.
		var existing = transaction.execute(status -> repository.findByIdentity(identity, loginGeneration));
		return existing.orElseGet(() -> provisionVerified(identity, null, loginGeneration, documents));
	}

	public Account confirmOperatorLogin(VerifiedIdentity identity, long loginGeneration) {
        return transaction.execute(status -> repository.findByIdentity(identity, loginGeneration)
            .filter(account -> !AccountTiers.isTest(account.id()) && repository.isActiveOperator(account.id()))
            .orElseThrow(LoginAttemptSuperseded::new));
    }

    public Account confirmExistingLogin(VerifiedIdentity identity, long loginGeneration, java.util.UUID owner) {
		return transaction.execute(status -> repository.findByIdentity(identity, loginGeneration)
				.filter(account -> owner.equals(account.id())).orElseThrow(LoginAttemptSuperseded::new));
	}

	public java.util.Optional<Account> existing(VerifiedIdentity identity, long generation) {
        return repository.findByIdentity(identity, generation);
    }

    /** Caller holds the login boundary in the same transaction as OTP consumption (if needed). */
    public Account joinGoogle(VerifiedIdentity google, VerifiedIdentity email, long generation,
                              SignupDocuments.Presented documents, java.util.UUID expectedOwner) {
        if (google.provider() != VerifiedIdentity.Provider.GOOGLE || email.provider() != VerifiedIdentity.Provider.EMAIL
                || repository.lockLoginGeneration() != generation || repository.findByIdentity(google, generation).isPresent())
            throw new LoginAttemptSuperseded();
        var existing = repository.findByIdentity(email, generation);
        Account account;
        if (expectedOwner == null) {
            if (existing.isPresent()) throw new LoginAttemptSuperseded();
            if (documents == null || !documents.versions().current()) throw new SignupDocumentsRequired();
            account = repository.createUser(null);
            if (!repository.claimIdentity(account,email,generation)) throw new LoginAttemptSuperseded();
            repository.recordSignupDocuments(account.id(),documents);
            repository.insertInitialWorkoutData(account.id(),account.dataGeneration());
        } else {
            account = existing.filter(owner -> expectedOwner.equals(owner.id()) && !AccountTiers.isTest(owner.id()))
                    .orElseThrow(LoginAttemptSuperseded::new);
        }
        if (!repository.claimIdentity(account,google,generation)) throw new LoginAttemptSuperseded();
        return account;
    }

    public void requireCurrentGoogleLogin(java.util.UUID owner, VerifiedIdentity google, long generation) {
        repository.findByIdentity(google,generation).filter(account -> owner.equals(account.id()))
                .orElseThrow(LoginAttemptSuperseded::new);
    }

    private Account provisionVerified(VerifiedIdentity identity, String nickname, Long loginGeneration, SignupDocuments.Presented documents) {
		Objects.requireNonNull(identity, "identity");
		var account = transaction.execute(status -> {
			long currentGeneration = repository.lockLoginGeneration();
			var existing = repository.findByIdentity(identity, loginGeneration);
			if (existing.isPresent()) {
				return existing.get();
			}
			if (loginGeneration != null && loginGeneration != currentGeneration) {
				throw new LoginAttemptSuperseded();
			}
			if (loginGeneration != null && (documents == null || !documents.versions().current())) {
				throw new SignupDocumentsRequired();
			}
			if (identity.provider() != VerifiedIdentity.Provider.EMAIL) throw new LoginAttemptSuperseded();
			var created = repository.createUser(nickname);
			if (!repository.claimIdentity(created, identity, currentGeneration)) {
				// A concurrent winner committed this credential. Roll back the losing user as well.
				status.setRollbackOnly();
				return null;
			}
			repository.insertInitialWorkoutData(created.id(), created.dataGeneration());
			if (loginGeneration != null) repository.recordSignupDocuments(created.id(), documents);
			return created;
		});
		if (account != null) {
			return account;
		}
		// Read the winner in a fresh transaction, after the losing transaction has fully rolled back.
		return transaction.execute(status -> repository.findByIdentity(identity, loginGeneration)
				.orElseThrow(LoginAttemptSuperseded::new));
	}

	public static final class SignupDocumentsRequired extends RuntimeException {}

	public static class LoginAttemptSuperseded extends RuntimeException {
		public LoginAttemptSuperseded() {
			super("Login attempt needs a fresh start");
		}
	}

	/** Raised only after the credential was proved. A caller that does not explain suspensions treats it as an ordinary refusal. */
	public static final class AccountSuspended extends LoginAttemptSuperseded {
		private final String reason;

		AccountSuspended(String reason) { this.reason = reason; }

		/** POLICY_VIOLATION, USER_REQUEST or OPERATIONS. */
		public String reason() { return reason; }
	}
}
