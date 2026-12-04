package com.overload.overload_server.account;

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
import static com.overload.overload_server.workout.WorkoutWriteFailure.Reason.WRITE_CONFLICT;

@Service
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
class WorkoutResetService {
	private final AccountRepository accounts;
	private final WorkoutDataDeletion deletion;
	private final IdentityChangeAuthorization authorization;
	private final TransactionTemplate transaction;

	WorkoutResetService(AccountRepository accounts, WorkoutDataDeletion deletion,
			IdentityChangeAuthorization authorization, PlatformTransactionManager manager) {
		this.accounts = accounts;
		this.deletion = deletion;
		this.authorization = authorization;
		this.transaction = new TransactionTemplate(manager);
		transaction.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
	}

	long reset(SessionReauthentication.Snapshot session, long expectedGeneration) {
		return TransactionExecution.execute(transaction, () -> {
			var owner = session.userId();
			long generation = accounts.lockWorkoutGeneration(owner)
					.orElseThrow(SessionReauthentication.SessionChanged::new);
			if (generation != expectedGeneration) throw new WorkoutWriteFailure(DATA_GENERATION_MISMATCH);

			authorization.requireRecentEmailOwnership(session);
			if (generation == Long.MAX_VALUE) throw new WorkoutWriteFailure(WRITE_CONFLICT);

			deletion.delete(owner, generation);
			long next = accounts.advanceWorkoutGeneration(owner, generation);
			accounts.insertInitialWorkoutData(owner, next);
			return next;
		});
	}
}
