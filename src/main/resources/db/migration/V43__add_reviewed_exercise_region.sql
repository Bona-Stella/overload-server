SET LOCAL lock_timeout = '5s';
SET LOCAL statement_timeout = '30s';

ALTER TABLE standard_exercise
    ADD COLUMN reviewed_region_code text,
    ADD CONSTRAINT standard_exercise_reviewed_region_check CHECK (
        reviewed_region_code IS NULL OR (
            splits_reviewed AND reviewed_region_code IN ('CHEST', 'BACK', 'SHOULDERS', 'ARMS', 'LEGS', 'CORE')
        )
    );
