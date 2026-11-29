ALTER TABLE workout_sessions ADD COLUMN original_combination_changed BOOLEAN NOT NULL DEFAULT false;

CREATE FUNCTION preserve_workout_combination_change() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF (OLD.original_combination_changed OR OLD.status <> 'ACTIVE')
       AND NEW.original_combination_changed IS DISTINCT FROM OLD.original_combination_changed THEN
        RAISE EXCEPTION 'Immutable workout combination change' USING ERRCODE = '23514';
    END IF;
    RETURN NEW;
END;
$$;
CREATE TRIGGER workout_combination_change_immutable BEFORE UPDATE ON workout_sessions
    FOR EACH ROW EXECUTE FUNCTION preserve_workout_combination_change();

CREATE TABLE workout_assessment_benchmarks (
    user_id UUID NOT NULL,
    data_generation BIGINT NOT NULL,
    session_id UUID NOT NULL,
    session_exercise_id UUID NOT NULL,
    kind TEXT NOT NULL CHECK (kind = 'WEIGHT'),
    context_key TEXT NOT NULL,
    rule_version TEXT NOT NULL CHECK (rule_version = 'task009-completion-v2'),
    reps_sum BIGINT NOT NULL CHECK (reps_sum > 0),
    ended_at TIMESTAMPTZ NOT NULL CHECK (isfinite(ended_at)),
    PRIMARY KEY (session_id, session_exercise_id),
    FOREIGN KEY (user_id, data_generation, session_id) REFERENCES workout_sessions(user_id, data_generation, id),
    FOREIGN KEY (session_id, session_exercise_id, kind) REFERENCES session_exercises(session_id, id, kind)
);
CREATE INDEX workout_assessment_benchmark_rank ON workout_assessment_benchmarks
    (user_id, data_generation, context_key, rule_version, reps_sum DESC, ended_at DESC, session_id ASC);

CREATE FUNCTION preserve_workout_assessment_benchmark() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    RAISE EXCEPTION 'Immutable workout benchmark projection' USING ERRCODE = '23514';
END;
$$;
CREATE TRIGGER workout_assessment_benchmark_immutable BEFORE UPDATE ON workout_assessment_benchmarks
    FOR EACH ROW EXECUTE FUNCTION preserve_workout_assessment_benchmark();

-- Insertion order under the routine lock also distinguishes events with the same timestamp.
CREATE SEQUENCE progress_change_approval_order;
ALTER TABLE progress_change_events ADD COLUMN approval_order BIGINT;
ALTER TABLE progress_change_events ALTER COLUMN approval_order SET DEFAULT nextval('progress_change_approval_order');
ALTER SEQUENCE progress_change_approval_order OWNED BY progress_change_events.approval_order;
CREATE INDEX progress_change_latest_approval ON progress_change_events
    (user_id, data_generation, routine_id, placement_id, approval_order DESC NULLS LAST, recorded_at DESC, id DESC);
ALTER TABLE session_weight_approval_requests ADD COLUMN expected_approval_event_id UUID REFERENCES progress_change_events(id);
