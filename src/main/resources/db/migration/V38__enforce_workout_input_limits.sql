SET LOCAL lock_timeout = '5s';
SET LOCAL statement_timeout = '30s';

ALTER TABLE routine_weight_placements ADD CONSTRAINT routine_weight_input_limits_check CHECK (
    initial_weight <= 1000 AND approved_weight <= 1000
    AND set_count <= 100 AND min_reps <= 999 AND max_reps <= 999
);

ALTER TABLE user_workout_settings ADD CONSTRAINT workout_rest_input_limits_check CHECK (
    rest_low_seconds <= 3600 AND rest_medium_seconds <= 3600 AND rest_high_seconds <= 3600
);

ALTER TABLE session_weight_approval_requests ADD CONSTRAINT workout_approval_input_limits_check CHECK (
    previous_weight <= 1000 AND next_weight <= 1000
);

ALTER TABLE progress_change_events ADD CONSTRAINT progress_change_input_limits_check CHECK (
    previous_weight <= 1000 AND next_weight <= 1000
);

ALTER TABLE performed_sets
    ADD CONSTRAINT performed_set_input_limits_check CHECK (
        reps <= 999 AND weight <= 1000
        AND (approved_weight_at_recording IS NULL OR approved_weight_at_recording <= 1000)
    ),
    DROP CONSTRAINT performed_sets_bodyweight_load_check,
    ADD CONSTRAINT performed_sets_bodyweight_load_check CHECK (
        CASE WHEN load_type IS DISTINCT FROM 'BODYWEIGHT' THEN bodyweight_load IS NULL
            WHEN jsonb_typeof(bodyweight_load) = 'object'
                AND bodyweight_load - 'additionalWeightKg' = '{}'::jsonb
                AND jsonb_typeof(bodyweight_load->'additionalWeightKg') = 'string'
                AND bodyweight_load->>'additionalWeightKg' ~ '^(0|[1-9][0-9]{0,3})(\.[0-9]{0,5}[1-9])?$'
            THEN (bodyweight_load->>'additionalWeightKg')::numeric <= 1000
            ELSE FALSE
        END
    );
