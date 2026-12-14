SET LOCAL lock_timeout = '5s';
SET LOCAL statement_timeout = '30s';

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
 -- Retirement frees the calendar slot while the session keeps its original foreign key and plans.
 IF TG_OP='UPDATE' AND (NEW.current_plan IS DISTINCT FROM OLD.current_plan
   OR (OLD.deleted_at IS NOT NULL AND NEW.deleted_at IS DISTINCT FROM OLD.deleted_at))
   AND EXISTS(SELECT 1 FROM workout_sessions WHERE deload_plan_id=OLD.id AND abandoned_at IS NULL) THEN
   RAISE EXCEPTION 'Started deload plan is frozen' USING ERRCODE='23514';
 END IF;
 RETURN NEW;
END $$;
