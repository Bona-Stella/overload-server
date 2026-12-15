package com.overload.overload_server.account;

import com.overload.overload_server.workout.WorkoutWriteFailure;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.util.UUID;

/** Physical removal of one owner's workout data. The caller holds the owner row lock. */
@Repository
class WorkoutDataDeletion {
	private final JdbcTemplate jdbc;

	WorkoutDataDeletion(JdbcTemplate jdbc) {
		this.jdbc = jdbc;
	}

	long resetLockedGeneration(AccountRepository accounts, UUID owner, long generation) {
		if (!TransactionSynchronizationManager.isActualTransactionActive()) {
			throw new IllegalStateException("Reset requires the transaction holding the owner lock");
		}
		if (generation == Long.MAX_VALUE) throw new WorkoutWriteFailure(WorkoutWriteFailure.Reason.WRITE_CONFLICT);
		delete(owner, generation);
		long next = accounts.advanceWorkoutGeneration(owner, generation);
		accounts.insertInitialWorkoutData(owner, next);
		return next;
	}

	@Transactional(propagation = Propagation.MANDATORY)
	public void delete(UUID owner, long generation) {
		jdbc.queryForList("SELECT delete_owner_workout(?, ?)", owner, generation);
	}
}
