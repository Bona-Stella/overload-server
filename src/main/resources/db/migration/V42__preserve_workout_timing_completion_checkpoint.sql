ALTER TABLE workout_sessions ADD COLUMN timing_completed_at_checkpoint boolean NOT NULL DEFAULT false;

CREATE OR REPLACE FUNCTION preserve_closed_workout_timeline() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF OLD.status <> 'ACTIVE' AND (
        NEW.workout_timeline IS DISTINCT FROM OLD.workout_timeline
        OR NEW.timing_editor_started_at IS DISTINCT FROM OLD.timing_editor_started_at
        OR NEW.timing_completed_at_checkpoint IS DISTINCT FROM OLD.timing_completed_at_checkpoint
    ) THEN
        RAISE EXCEPTION 'Closed workout timeline is immutable';
    END IF;
    RETURN NEW;
END;
$$;
