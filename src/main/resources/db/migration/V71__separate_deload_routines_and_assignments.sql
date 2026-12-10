SET LOCAL lock_timeout = '5s';
SET LOCAL statement_timeout = '30s';

CREATE TABLE deload_routines (
    id UUID PRIMARY KEY,
    user_id UUID NOT NULL,
    data_generation BIGINT NOT NULL,
    content JSONB NOT NULL CHECK (jsonb_typeof(content) = 'object'),
    retained BOOLEAN NOT NULL,
    version BIGINT NOT NULL DEFAULT 0 CHECK (version >= 0),
    created_at TIMESTAMPTZ NOT NULL CHECK (isfinite(created_at)),
    updated_at TIMESTAMPTZ NOT NULL CHECK (isfinite(updated_at) AND updated_at >= created_at),
    UNIQUE (user_id, data_generation, id),
    FOREIGN KEY (user_id, data_generation) REFERENCES users(id, data_generation)
);

ALTER TABLE deload_temporary_plans ADD COLUMN routine_id UUID,
    ADD CONSTRAINT deload_assignment_routine_scope
    FOREIGN KEY (user_id, data_generation, routine_id)
    REFERENCES deload_routines(user_id, data_generation, id) ON DELETE SET NULL (routine_id);
CREATE INDEX deload_assignment_routine ON deload_temporary_plans(routine_id) WHERE routine_id IS NOT NULL;
DROP TABLE deload_free_rest_days;

CREATE OR REPLACE FUNCTION guard_deload_initial_plan() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE first_date DATE;
BEGIN
 SELECT start_date INTO first_date FROM deload_periods
 WHERE id=NEW.period_id AND user_id=NEW.user_id AND data_generation=NEW.data_generation;
 IF NOT FOUND THEN RAISE EXCEPTION 'Deload plan owner missing' USING ERRCODE='23503'; END IF;
 IF NEW.planned_date<first_date OR NEW.planned_date>first_date+9 THEN
   RAISE EXCEPTION 'Invalid deload date' USING ERRCODE='23514';
 END IF;
 IF TG_OP='INSERT' THEN NEW.current_plan:=deload_initial_content(NEW.initial_plan);
 ELSIF ROW(NEW.id,NEW.user_id,NEW.data_generation,NEW.period_id,NEW.initial_plan,NEW.planned_date)
    IS DISTINCT FROM ROW(OLD.id,OLD.user_id,OLD.data_generation,OLD.period_id,OLD.initial_plan,OLD.planned_date)
    OR (NEW.routine_id IS NOT NULL AND NEW.routine_id IS DISTINCT FROM OLD.routine_id) THEN
   RAISE EXCEPTION 'Immutable deload assignment origin' USING ERRCODE='23514';
 END IF;
 IF TG_OP='UPDATE' AND ROW(NEW.current_plan,NEW.deleted_at) IS DISTINCT FROM ROW(OLD.current_plan,OLD.deleted_at)
  AND EXISTS(SELECT 1 FROM workout_sessions WHERE deload_plan_id=OLD.id AND abandoned_at IS NULL) THEN
   RAISE EXCEPTION 'Started deload plan is frozen' USING ERRCODE='23514';
 END IF;
 RETURN NEW;
END $$;
