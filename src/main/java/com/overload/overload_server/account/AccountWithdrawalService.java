package com.overload.overload_server.account;

import com.overload.overload_server.auth.email.AccountOtpDeletion;
import com.overload.overload_server.auth.identity.IdentityChangeAuthorization;
import com.overload.overload_server.persistence.TransactionExecution;
import com.overload.overload_server.security.SessionReauthentication;
import com.overload.overload_server.workout.WorkoutWriteFailure;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import static com.overload.overload_server.workout.WorkoutWriteFailure.Reason.DATA_GENERATION_MISMATCH;

@Service
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
public class AccountWithdrawalService {
	private final AccountRepository accounts;
	private final WorkoutDataDeletion workouts;
	private final AccountOtpDeletion otp;
	private final IdentityChangeAuthorization authorization;
	private final TransactionTemplate transaction;

	AccountWithdrawalService(AccountRepository accounts, WorkoutDataDeletion workouts, AccountOtpDeletion otp,
			IdentityChangeAuthorization authorization, PlatformTransactionManager manager) {
		this.accounts = accounts;
		this.workouts = workouts;
		this.otp = otp;
		this.authorization = authorization;
		this.transaction = new TransactionTemplate(manager);
		transaction.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
	}

	void withdraw(SessionReauthentication.Snapshot session, long expectedGeneration) {
		TransactionExecution.observe("account", "account.withdrawal", transaction, () -> {
			// OTP issuance and new credential ownership take this boundary before other row locks.
			accounts.advanceLoginGeneration();
			var owner = session.userId();
			long generation = accounts.lockWorkoutGeneration(owner)
					.orElseThrow(SessionReauthentication.SessionChanged::new);
			if (generation != expectedGeneration) throw new WorkoutWriteFailure(DATA_GENERATION_MISMATCH);

			authorization.validateRecentEmailOwnership(session);
			deleteLockedAccount(owner, generation);
			return null;
		});
	}
    /** Called in the authorized withdrawal transaction after locking the owner and login boundary. */
    public void deleteLockedAccount(java.util.UUID owner, long generation) {
        if (!org.springframework.transaction.support.TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new IllegalStateException("Account deletion requires a transaction");
        }
        workouts.delete(owner, generation);
        otp.delete(owner);
        accounts.deleteAccount(owner);
    }
}
