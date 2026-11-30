SET LOCAL lock_timeout = '5s';
SET LOCAL statement_timeout = '30s';

ALTER TABLE user_workout_settings
    DROP CONSTRAINT workout_rest_input_limits_check,
    DROP COLUMN rest_low_seconds,
    DROP COLUMN rest_medium_seconds,
    DROP COLUMN rest_high_seconds,
    ADD COLUMN reps1_to5_seconds integer NOT NULL DEFAULT 180 CHECK (reps1_to5_seconds BETWEEN 0 AND 3600),
    ADD COLUMN reps6_to10_seconds integer NOT NULL DEFAULT 150 CHECK (reps6_to10_seconds BETWEEN 0 AND 3600),
    ADD COLUMN reps11_to12_seconds integer NOT NULL DEFAULT 120 CHECK (reps11_to12_seconds BETWEEN 0 AND 3600),
    ADD COLUMN reps13_plus_seconds integer NOT NULL DEFAULT 90 CHECK (reps13_plus_seconds BETWEEN 0 AND 3600),
    ADD COLUMN visual text NOT NULL DEFAULT 'FLASH' CHECK (visual IN ('OFF', 'DIM', 'FLASH')),
    ADD COLUMN top boolean NOT NULL DEFAULT true,
    ADD COLUMN bottom boolean NOT NULL DEFAULT true,
    ADD COLUMN threshold_seconds integer NOT NULL DEFAULT 5 CHECK (threshold_seconds IN (3, 5, 10)),
    ADD COLUMN end_sound boolean NOT NULL DEFAULT true,
    ADD COLUMN middle_sound boolean NOT NULL DEFAULT false,
    ADD COLUMN middle_at_seconds integer NOT NULL DEFAULT 30 CHECK (middle_at_seconds IN (20, 30, 60)),
    ADD COLUMN volume integer NOT NULL DEFAULT 70 CHECK (volume BETWEEN 0 AND 100);
