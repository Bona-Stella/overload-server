SET LOCAL lock_timeout = '5s';
SET LOCAL statement_timeout = '30s';

ALTER TABLE user_workout_settings ADD COLUMN rest_intervals jsonb;

UPDATE user_workout_settings
SET rest_intervals = jsonb_build_array(
    jsonb_build_object('minReps', 1,  'maxReps', 5,    'seconds', reps1_to5_seconds),
    jsonb_build_object('minReps', 6,  'maxReps', 10,   'seconds', reps6_to10_seconds),
    jsonb_build_object('minReps', 11, 'maxReps', 12,   'seconds', reps11_to12_seconds),
    jsonb_build_object('minReps', 13, 'maxReps', NULL, 'seconds', reps13_plus_seconds)
);

ALTER TABLE user_workout_settings
    ALTER COLUMN rest_intervals SET DEFAULT '[
        {"minReps": 1, "maxReps": 5, "seconds": 180},
        {"minReps": 6, "maxReps": 10, "seconds": 150},
        {"minReps": 11, "maxReps": 12, "seconds": 120},
        {"minReps": 13, "maxReps": null, "seconds": 90}
    ]'::jsonb,
    ALTER COLUMN rest_intervals SET NOT NULL,
    ADD CONSTRAINT user_workout_settings_rest_intervals_check
        CHECK (
            jsonb_typeof(rest_intervals) = 'array' AND rest_intervals <> '[]'::jsonb
            AND NOT jsonb_path_exists(rest_intervals, 'strict $[*] ? (@.type() != "object")', '{}'::jsonb, true)
            AND NOT jsonb_path_exists(rest_intervals, 'lax $[*] ? (
                !(exists (@.seconds)) || @.seconds.type() != "number"
                || @.seconds < 0 || @.seconds > 3600 || @.seconds.floor() != @.seconds
            )')
        ),
    DROP COLUMN reps1_to5_seconds,
    DROP COLUMN reps6_to10_seconds,
    DROP COLUMN reps11_to12_seconds,
    DROP COLUMN reps13_plus_seconds;
