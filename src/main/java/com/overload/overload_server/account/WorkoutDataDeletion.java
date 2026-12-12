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
		jdbc.update("DELETE FROM daily_training_assessments WHERE user_id = ? AND data_generation = ?", owner, generation);
		jdbc.update("DELETE FROM workout_assessment_benchmarks WHERE user_id = ? AND data_generation = ?", owner, generation);
		jdbc.update("""
				DELETE FROM record_change_events e USING workout_sessions s
				WHERE e.session_id = s.id AND s.user_id = ? AND s.data_generation = ?
				""", owner, generation);
		jdbc.update("""
				DELETE FROM performed_sets p USING workout_sessions s
				WHERE p.session_id = s.id AND s.user_id = ? AND s.data_generation = ?
				""", owner, generation);
		jdbc.update("""
				DELETE FROM cardio_results c USING workout_sessions s
				WHERE c.session_id = s.id AND s.user_id = ? AND s.data_generation = ?
				""", owner, generation);

		// Requests can point to an earlier event, and events point back to their producing request.
		jdbc.update("""
				UPDATE session_weight_approval_requests r SET expected_approval_event_id = NULL
				FROM workout_sessions s
				WHERE r.session_id = s.id AND s.user_id = ? AND s.data_generation = ?
				  AND r.expected_approval_event_id IS NOT NULL
				""", owner, generation);
		jdbc.update("DELETE FROM progress_change_events WHERE user_id = ? AND data_generation = ?", owner, generation);
		jdbc.update("""
				DELETE FROM session_weight_approval_requests r USING workout_sessions s
				WHERE r.session_id = s.id AND s.user_id = ? AND s.data_generation = ?
				""", owner, generation);
		jdbc.update("DELETE FROM session_exercises WHERE user_id = ? AND data_generation = ?", owner, generation);
		jdbc.update("DELETE FROM workout_sessions WHERE user_id = ? AND data_generation = ?", owner, generation);

		jdbc.update("DELETE FROM deload_weekly_assessments WHERE user_id = ? AND data_generation = ?", owner, generation);
		jdbc.update("DELETE FROM deload_policies WHERE user_id = ? AND data_generation = ?", owner, generation);
		jdbc.update("DELETE FROM deload_analysis_versions WHERE user_id = ? AND data_generation = ?", owner, generation);
		jdbc.update("DELETE FROM deload_temporary_plans WHERE user_id = ? AND data_generation = ?", owner, generation);
		jdbc.update("DELETE FROM deload_routines WHERE user_id = ? AND data_generation = ?", owner, generation);
		jdbc.update("DELETE FROM deload_periods WHERE user_id = ? AND data_generation = ?", owner, generation);

		jdbc.update("DELETE FROM workout_calendar_control WHERE user_id = ? AND data_generation = ?", owner, generation);
		jdbc.update("DELETE FROM weekly_schedule_versions WHERE user_id = ? AND data_generation = ?", owner, generation);
		jdbc.update("DELETE FROM weekly_schedule_state WHERE user_id = ? AND data_generation = ?", owner, generation);
		jdbc.update("DELETE FROM weekly_schedule_presets WHERE user_id = ? AND data_generation = ?", owner, generation);
		jdbc.update("DELETE FROM routine_plan_history WHERE user_id = ? AND data_generation = ?", owner, generation);
		jdbc.update("DELETE FROM routine_weight_placements WHERE user_id = ? AND data_generation = ?", owner, generation);
		jdbc.update("DELETE FROM routine_cardio_placements WHERE user_id = ? AND data_generation = ?", owner, generation);
		jdbc.update("DELETE FROM routines WHERE user_id = ? AND data_generation = ?", owner, generation);

		// The memo's writer revisions follow its foreign key ON DELETE CASCADE.
		jdbc.update("DELETE FROM exercise_combination_memos WHERE user_id = ? AND data_generation = ?", owner, generation);
		jdbc.update("DELETE FROM user_workout_settings WHERE user_id = ? AND data_generation = ?", owner, generation);
	}
}
