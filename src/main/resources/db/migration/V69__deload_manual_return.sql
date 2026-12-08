ALTER TABLE deload_periods ADD COLUMN returned_to_general boolean NOT NULL DEFAULT false;
ALTER TABLE deload_periods ADD CONSTRAINT deload_manual_return_requires_completion
    CHECK (NOT returned_to_general OR (status = 'COMPLETED' AND end_reason IS NOT DISTINCT FROM 'MANUAL_COMPLETION'));

CREATE OR REPLACE FUNCTION guard_deload_period_end() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF OLD.status <> 'ACTIVE' THEN
        IF OLD.end_reason = 'MANUAL_COMPLETION' AND NOT OLD.returned_to_general AND NEW.returned_to_general
           AND (to_jsonb(NEW) - ARRAY['returned_to_general','recommended_end_date','maximum_end_date'])
               = (to_jsonb(OLD) - ARRAY['returned_to_general','recommended_end_date','maximum_end_date']) THEN
            RETURN NEW;
        END IF;
        RAISE EXCEPTION 'Immutable ended deload period' USING ERRCODE='23514';
    END IF;
    IF NEW.returned_to_general OR (NEW.status <> 'ACTIVE'
        AND (NEW.end_reason IS NULL OR NEW.version <> OLD.version+1 OR NEW.updated_at < OLD.updated_at)) THEN
        RAISE EXCEPTION 'Invalid deload termination' USING ERRCODE='23514';
    END IF;
    RETURN NEW;
END $$;
