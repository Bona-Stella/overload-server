SET LOCAL lock_timeout = '5s';
SET LOCAL statement_timeout = '30s';

-- Both rest times stay stored; the mode chooses the one that the timer uses.
ALTER TABLE user_workout_settings
    ADD COLUMN rest_mode text NOT NULL DEFAULT 'INTERVALS',
    ADD COLUMN uniform_rest_seconds integer NOT NULL DEFAULT 120,
    ADD CONSTRAINT user_workout_settings_rest_mode_check CHECK (rest_mode IN ('UNIFORM', 'INTERVALS')),
    ADD CONSTRAINT user_workout_settings_uniform_rest_seconds_check CHECK (uniform_rest_seconds BETWEEN 0 AND 3600);
