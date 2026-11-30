SET LOCAL lock_timeout = '5s';
SET LOCAL statement_timeout = '30s';

ALTER TABLE session_exercises
    ADD COLUMN replaces_initial_exercise_id uuid,
    ADD COLUMN replacement_classification jsonb,
    ADD CONSTRAINT session_replacement_same_session
        FOREIGN KEY (session_id, replaces_initial_exercise_id, kind) REFERENCES session_exercises (session_id, id, kind),
    ADD CONSTRAINT session_replacement_weight_evidence CHECK (
        (replaces_initial_exercise_id IS NULL AND replacement_classification IS NULL)
        OR (kind='WEIGHT' AND replaces_initial_exercise_id IS NOT NULL AND replaces_initial_exercise_id<>id
            AND replacement_classification IS NOT NULL AND jsonb_typeof(replacement_classification)='object')
    );
