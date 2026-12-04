SET LOCAL lock_timeout = '5s';
SET LOCAL statement_timeout = '30s';

ALTER TABLE routines
    ADD COLUMN import_request_id UUID,
    ADD COLUMN import_request_hash TEXT,
    ADD COLUMN import_result JSONB,
    ADD CONSTRAINT routine_import_metadata_check CHECK (
        (import_request_id IS NULL AND import_request_hash IS NULL AND import_result IS NULL)
        OR (import_request_id IS NOT NULL AND import_request_hash IS NOT NULL
            AND import_request_hash ~ '^[0-9a-f]{64}$' AND import_result IS NOT NULL
            AND jsonb_typeof(import_result) = 'object')
    );

CREATE UNIQUE INDEX routines_import_request_unique
    ON routines (user_id, data_generation, import_request_id)
    WHERE import_request_id IS NOT NULL;
