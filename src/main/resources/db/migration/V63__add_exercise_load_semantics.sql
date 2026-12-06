SET LOCAL lock_timeout = '5s';
SET LOCAL statement_timeout = '30s';

ALTER TABLE standard_exercise ADD COLUMN load_semantics text;
UPDATE standard_exercise SET load_semantics = 'RESISTANCE' WHERE record_method = 'SETS_REPS';
ALTER TABLE standard_exercise
    ALTER COLUMN load_semantics SET DEFAULT 'RESISTANCE',
    ADD CONSTRAINT standard_exercise_load_semantics_check CHECK (
        (record_method = 'SETS_REPS' AND load_semantics IS NOT NULL AND load_semantics IN ('RESISTANCE', 'ASSISTANCE'))
        OR (record_method <> 'SETS_REPS' AND load_semantics IS NULL)
    );

CREATE FUNCTION preserve_exercise_load_semantics() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF NEW.load_semantics IS DISTINCT FROM OLD.load_semantics THEN
        RAISE EXCEPTION 'Standard exercise load semantics cannot change' USING ERRCODE = '23514';
    END IF;
    RETURN NEW;
END;
$$;

CREATE TRIGGER standard_exercise_immutable_load_semantics
    BEFORE UPDATE ON standard_exercise
    FOR EACH ROW EXECUTE FUNCTION preserve_exercise_load_semantics();
