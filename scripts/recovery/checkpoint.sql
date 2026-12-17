BEGIN;
ALTER TABLE recovery_guard.state ADD COLUMN IF NOT EXISTS active_source text;
ALTER TABLE recovery_guard.state ADD COLUMN IF NOT EXISTS event_floor bigint NOT NULL DEFAULT 0;
ALTER TABLE recovery_guard.state ADD COLUMN IF NOT EXISTS prepared_backup uuid;
ALTER TABLE recovery_guard.backups ADD COLUMN IF NOT EXISTS checkpoint_candidate boolean NOT NULL DEFAULT false;
CREATE TABLE IF NOT EXISTS recovery_guard.checkpoint (
    singleton boolean PRIMARY KEY CHECK (singleton),
    backup_id uuid NOT NULL,
    floor bigint NOT NULL,
    digest text NOT NULL,
    validation_target text NOT NULL,
    validated_at timestamptz NOT NULL DEFAULT clock_timestamp()
);
CREATE TABLE IF NOT EXISTS recovery_guard.checkpoint_auth (
    owner uuid PRIMARY KEY,
    auth_version uuid NOT NULL
);

CREATE OR REPLACE FUNCTION recovery_guard.verify_history() RETURNS void
LANGUAGE plpgsql SET search_path = pg_catalog, recovery_guard AS $$
DECLARE expected bigint;
DECLARE retained_after bigint;
BEGIN
    SELECT event_count, event_floor INTO STRICT expected, retained_after FROM state;
    IF retained_after > expected OR
        (SELECT count(*) = expected - retained_after AND coalesce(min(number), retained_after + 1) = retained_after + 1
         AND coalesce(max(number), retained_after) = expected FROM events) IS DISTINCT FROM true OR
        EXISTS (SELECT FROM checkpoint WHERE floor <> retained_after) OR
        (retained_after > 0 AND NOT EXISTS (SELECT FROM checkpoint)) THEN
        RAISE EXCEPTION 'Recovery history is incomplete';
    END IF;
    IF EXISTS (SELECT FROM events WHERE outcome = 'PENDING') THEN
        RAISE EXCEPTION 'Recovery history has unresolved transactions';
    END IF;
END;
$$;
COMMIT;
