ALTER TABLE workout_sessions ADD COLUMN workout_timeline jsonb;
ALTER TABLE workout_sessions ADD COLUMN timing_editor_started_at timestamptz;

ALTER TABLE workout_sessions ADD CONSTRAINT workout_timeline_shape CHECK (
    workout_timeline IS NULL OR (
        jsonb_typeof(workout_timeline) = 'object'
        AND workout_timeline ?& ARRAY['schemaVersion', 'throughAt', 'complete', 'phases']
        AND workout_timeline->'schemaVersion' = '1'::jsonb
        AND jsonb_typeof(workout_timeline->'throughAt') = 'string'
        AND jsonb_typeof(workout_timeline->'complete') = 'boolean'
        AND jsonb_typeof(workout_timeline->'phases') = 'array'
        AND jsonb_array_length(workout_timeline->'phases') <= 10000
    )
);

CREATE FUNCTION preserve_closed_workout_timeline() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF OLD.status <> 'ACTIVE' AND (
        NEW.workout_timeline IS DISTINCT FROM OLD.workout_timeline
        OR NEW.timing_editor_started_at IS DISTINCT FROM OLD.timing_editor_started_at
    ) THEN
        RAISE EXCEPTION 'Closed workout timeline is immutable';
    END IF;
    RETURN NEW;
END;
$$;
CREATE TRIGGER workout_timeline_immutable BEFORE UPDATE ON workout_sessions
    FOR EACH ROW EXECUTE FUNCTION preserve_closed_workout_timeline();
