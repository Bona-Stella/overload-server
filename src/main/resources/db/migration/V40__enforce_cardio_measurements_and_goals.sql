SET LOCAL lock_timeout = '5s';
SET LOCAL statement_timeout = '30s';

ALTER TABLE routine_cardio_placements
    ADD COLUMN heart_rate_min_bpm INTEGER,
    ADD COLUMN heart_rate_max_bpm INTEGER,
    ADD COLUMN cadence_min INTEGER,
    ADD COLUMN cadence_max INTEGER,
    ADD CONSTRAINT routine_cardio_target_limits CHECK (
        (target_distance IS NULL OR target_distance <= 500)
        AND (intensity_mode IS DISTINCT FROM 'PACE' OR intensity_value <= 60)
        AND (resistance IS NULL OR activity_id IS DISTINCT FROM 'ca000000-0000-4000-8000-000000000008'::uuid)
    ),
    ADD CONSTRAINT routine_cardio_heart_rate_range CHECK (
        (heart_rate_min_bpm IS NULL OR heart_rate_min_bpm BETWEEN 1 AND 250)
        AND (heart_rate_max_bpm IS NULL OR heart_rate_max_bpm BETWEEN 1 AND 250)
        AND (heart_rate_min_bpm IS NULL OR heart_rate_max_bpm IS NULL OR heart_rate_min_bpm <= heart_rate_max_bpm)
    ),
    ADD CONSTRAINT routine_cardio_cadence_range CHECK (
        (kind IN ('TREADMILL', 'OUTDOOR', 'BIKE') OR (cadence_min IS NULL AND cadence_max IS NULL))
        AND (cadence_min IS NULL OR cadence_min BETWEEN 1 AND 300)
        AND (cadence_max IS NULL OR cadence_max BETWEEN 1 AND 300)
        AND (cadence_min IS NULL OR cadence_max IS NULL OR cadence_min <= cadence_max)
    );

ALTER TABLE cardio_results
    DROP CONSTRAINT cardio_measurement_shape,
    DROP CONSTRAINT cardio_results_distance_check,
    ADD CONSTRAINT cardio_results_bpm_limit CHECK (average_bpm BETWEEN 20 AND 250),
    ADD CONSTRAINT cardio_measurement_shape CHECK (
        measurement IS NULL OR (
            status = 'COMPLETED' AND jsonb_typeof(measurement) = 'object'
            AND measurement ?& ARRAY['actualSpeedKmh', 'distanceSource']
            AND measurement - ARRAY['actualSpeedKmh', 'distanceSource', 'actualInclinePercent'] = '{}'::jsonb
            AND CASE
                WHEN measurement->'actualSpeedKmh' = 'null'::jsonb THEN TRUE
                WHEN jsonb_typeof(measurement->'actualSpeedKmh') = 'string'
                    AND measurement->>'actualSpeedKmh' ~ '^(0|[1-9][0-9]{0,2})([.][0-9]{0,5}[1-9])?$'
                THEN (measurement->>'actualSpeedKmh')::numeric <= 100
                ELSE FALSE
            END
            AND CASE
                WHEN measurement->>'actualInclinePercent' IS NULL THEN TRUE
                WHEN jsonb_typeof(measurement->'actualInclinePercent') = 'string'
                    AND measurement->>'actualInclinePercent' ~ '^(0|[1-9][0-9]?)([.][0-9]{0,5}[1-9])?$'
                THEN (measurement->>'actualInclinePercent')::numeric <= 50
                ELSE FALSE
            END
            AND (measurement->>'distanceSource' IS NULL
                OR (measurement->>'distanceSource' IN ('MANUAL', 'CALCULATED') AND distance IS NOT NULL))
        )
    ),
    ADD CONSTRAINT cardio_results_distance_check CHECK (
        CASE WHEN measurement->>'distanceSource' = 'CALCULATED' THEN
            measurement->>'actualSpeedKmh' IS NOT NULL AND distance IS NOT NULL
            AND distance BETWEEN 0 AND 500
            AND distance = round((measurement->>'actualSpeedKmh')::numeric * active_ms / 3600000, 6)
        ELSE distance IS NULL OR distance BETWEEN 0.001 AND 500 END
    );

CREATE FUNCTION check_cardio_actual_incline_kind() RETURNS trigger
LANGUAGE plpgsql AS $$
BEGIN
    IF NEW.measurement->>'actualInclinePercent' IS NOT NULL AND NOT EXISTS (
        SELECT 1 FROM session_exercises
        WHERE session_id = NEW.session_id AND id = NEW.session_activity_id AND cardio_kind = 'TREADMILL'
    ) THEN
        RAISE EXCEPTION 'Actual incline requires a treadmill activity' USING ERRCODE = '23514';
    END IF;
    RETURN NEW;
END;
$$;

CREATE TRIGGER cardio_actual_incline_kind
    BEFORE INSERT OR UPDATE OF measurement ON cardio_results
    FOR EACH ROW EXECUTE FUNCTION check_cardio_actual_incline_kind();
