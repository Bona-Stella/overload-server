SET LOCAL lock_timeout = '5s';
SET LOCAL statement_timeout = '30s';

ALTER TABLE user_workout_settings ALTER COLUMN rest_intervals SET DEFAULT '[
    {"minReps": 1, "maxReps": 5, "seconds": 210},
    {"minReps": 6, "maxReps": 10, "seconds": 180},
    {"minReps": 11, "maxReps": 15, "seconds": 120},
    {"minReps": 16, "maxReps": null, "seconds": 90}
]'::jsonb;

COMMENT ON COLUMN users.data_generation IS
    'Server-managed workout data generation; incremented after deleting the previous generation.';

-- Signup starts at account creation. A reset starts a new analysis epoch in the new generation.
CREATE OR REPLACE FUNCTION guard_deload_analysis_version() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE previous deload_analysis_versions%ROWTYPE; created TIMESTAMPTZ;
BEGIN
    IF TG_OP='UPDATE' THEN RAISE EXCEPTION 'Immutable analysis version' USING ERRCODE='23514'; END IF;
    SELECT created_at INTO created FROM users WHERE id=NEW.user_id AND data_generation=NEW.data_generation FOR UPDATE;
    IF NOT FOUND THEN RAISE EXCEPTION 'Analysis owner missing' USING ERRCODE='23503'; END IF;
    SELECT * INTO previous FROM deload_analysis_versions WHERE user_id=NEW.user_id AND data_generation=NEW.data_generation ORDER BY version DESC LIMIT 1;
    IF NOT FOUND THEN
        IF NEW.version<>0 OR NEW.epoch<>0 OR NOT NEW.enabled OR NEW.reason NOT IN ('INITIAL','ADOPTED_INITIAL')
           OR NEW.recorded_at<>NEW.epoch_started_at OR NEW.epoch_started_at<created
           OR NEW.reason='INITIAL' AND (NEW.time_zone IS NOT NULL
               OR NEW.data_generation=0 AND NEW.epoch_started_at<>created) THEN
            RAISE EXCEPTION 'Invalid initial analysis' USING ERRCODE='23514';
        END IF;
    ELSE
        IF previous.version=9223372036854775807 OR NEW.version<>previous.version+1 OR NEW.recorded_at<previous.recorded_at
           OR previous.time_zone IS NOT NULL AND NEW.time_zone IS DISTINCT FROM previous.time_zone THEN
            RAISE EXCEPTION 'Invalid analysis version' USING ERRCODE='23514';
        END IF;
        IF NEW.reason='DELOAD_COMPLETED' THEN
            IF NOT previous.enabled OR NOT NEW.enabled OR NEW.epoch<>NEW.version OR NEW.time_zone IS NULL
               OR NOT EXISTS (SELECT 1 FROM deload_periods p WHERE p.id=NEW.completed_period_id
                   AND p.user_id=NEW.user_id AND p.data_generation=NEW.data_generation
                   AND p.status='COMPLETED' AND p.end_reason IS NOT NULL AND p.time_zone=NEW.time_zone
                   AND p.closed_at=NEW.epoch_started_at AND p.updated_at<=NEW.recorded_at) THEN
                RAISE EXCEPTION 'Invalid deload completion epoch' USING ERRCODE='23514';
            END IF;
        ELSIF NEW.reason='ENABLED' THEN
            IF previous.enabled OR NOT NEW.enabled OR NEW.epoch<>NEW.version OR NEW.epoch_started_at<>NEW.recorded_at OR NEW.time_zone IS NULL THEN
                RAISE EXCEPTION 'Invalid reactivation' USING ERRCODE='23514';
            END IF;
        ELSE
            IF NEW.epoch<>previous.epoch OR NEW.epoch_started_at<>previous.epoch_started_at
               OR NOT (NEW.reason='DISABLED' AND previous.enabled AND NOT NEW.enabled AND NEW.time_zone IS NOT NULL
                   OR NEW.reason='TIME_ZONE_SET' AND NEW.enabled=previous.enabled AND previous.time_zone IS NULL AND NEW.time_zone IS NOT NULL) THEN
                RAISE EXCEPTION 'Invalid analysis transition' USING ERRCODE='23514';
            END IF;
        END IF;
    END IF;
    RETURN NEW;
END $$;
