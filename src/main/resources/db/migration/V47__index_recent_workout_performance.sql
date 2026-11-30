SET LOCAL lock_timeout = '5s';
SET LOCAL statement_timeout = '30s';

CREATE INDEX workout_sessions_recent_finished
    ON workout_sessions(user_id, data_generation, ended_at DESC, id ASC)
    WHERE status = 'FINISHED' AND deleted_at IS NULL AND ended_at IS NOT NULL;

CREATE INDEX session_exercises_recent_weight
    ON session_exercises(user_id, data_generation, session_id, standard_exercise_id, id)
    WHERE kind = 'WEIGHT';

CREATE INDEX performed_sets_recent_weight
    ON performed_sets(session_id, manufacturer_id, load_type, completed_at DESC, ordinal DESC, id ASC)
    WHERE kind = 'WEIGHT' AND deleted_at IS NULL;
