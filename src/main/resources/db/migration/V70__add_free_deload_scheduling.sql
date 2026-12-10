SET LOCAL lock_timeout = '5s';
SET LOCAL statement_timeout = '30s';

ALTER TABLE deload_periods
    DROP CONSTRAINT deload_periods_method_check,
    DROP CONSTRAINT deload_periods_split_check,
    DROP CONSTRAINT deload_periods_check1,
    DROP CONSTRAINT deload_periods_check4,
    ADD CONSTRAINT deload_initial_method_split CHECK (
        (method, split) IN (('KEEP','ORIGINAL'), ('THREE','PPL'), ('THREE','EQUAL'),
            ('TWO','FRONT_BACK'), ('TWO','EQUAL'), ('FREE','FREE'), ('REST','REST'))),
    ADD CONSTRAINT deload_current_method_split CHECK (
        (current_method, current_split) IN (('KEEP','ORIGINAL'), ('THREE','PPL'), ('THREE','EQUAL'),
            ('TWO','FRONT_BACK'), ('TWO','EQUAL'), ('FREE','FREE'), ('REST','REST')));

ALTER TABLE deload_temporary_plans DROP CONSTRAINT deload_temporary_plans_position_check,
    ADD CONSTRAINT deload_temporary_plans_position_check CHECK (position BETWEEN 0 AND 9);

CREATE TABLE deload_free_rest_days (
    period_id UUID NOT NULL REFERENCES deload_periods(id) ON DELETE CASCADE,
    rest_date DATE NOT NULL CHECK (isfinite(rest_date)),
    PRIMARY KEY (period_id, rest_date)
);

CREATE OR REPLACE FUNCTION guard_deload_initial_plan() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE first_date DATE;
DECLARE plan_method TEXT;
BEGIN
 SELECT start_date, current_method INTO first_date, plan_method
 FROM deload_periods WHERE id=NEW.period_id AND user_id=NEW.user_id AND data_generation=NEW.data_generation;
 IF NOT FOUND THEN RAISE EXCEPTION 'Deload plan owner missing' USING ERRCODE='23503'; END IF;
 IF NEW.planned_date<first_date OR NEW.planned_date>first_date+(CASE WHEN TG_OP='INSERT' AND plan_method<>'FREE' THEN 6 ELSE 9 END) THEN
   RAISE EXCEPTION 'Invalid deload date' USING ERRCODE='23514';
 END IF;
 IF TG_OP='INSERT' THEN NEW.current_plan:=deload_initial_content(NEW.initial_plan);
 ELSIF ROW(NEW.id,NEW.user_id,NEW.data_generation,NEW.period_id,NEW.initial_plan) IS DISTINCT FROM ROW(OLD.id,OLD.user_id,OLD.data_generation,OLD.period_id,OLD.initial_plan) THEN
   RAISE EXCEPTION 'Immutable initial deload plan' USING ERRCODE='23514';
 END IF;
 IF TG_OP='UPDATE' AND ROW(NEW.current_plan,NEW.planned_date,NEW.deleted_at) IS DISTINCT FROM ROW(OLD.current_plan,OLD.planned_date,OLD.deleted_at)
  AND EXISTS(SELECT 1 FROM workout_sessions WHERE deload_plan_id=OLD.id AND abandoned_at IS NULL) THEN
   RAISE EXCEPTION 'Started deload plan is frozen' USING ERRCODE='23514';
 END IF;
 RETURN NEW;
END $$;
