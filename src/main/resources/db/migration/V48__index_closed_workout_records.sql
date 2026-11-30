SET LOCAL lock_timeout = '5s';
SET LOCAL statement_timeout = '30s';

CREATE INDEX workout_sessions_closed_record_order
    ON workout_sessions (user_id, data_generation, (coalesce(ended_at, closed_at)) DESC, id DESC)
    WHERE deleted_at IS NULL AND status IN ('FINISHED', 'AUTO_CLOSED');

CREATE INDEX workout_sessions_closed_record_date
    ON workout_sessions (user_id, data_generation, workout_date, id)
    WHERE deleted_at IS NULL AND status IN ('FINISHED', 'AUTO_CLOSED');

CREATE FUNCTION normalize_workout_record_name(value text) RETURNS text
    LANGUAGE sql IMMUTABLE STRICT PARALLEL SAFE
    RETURN normalize(lower(btrim(regexp_replace(normalize(value, NFKC),
        U&'[[:space:]\0085\1680\2000-\200A\2028\2029\202F\205F\3000]+', ' ', 'g'))), NFKC);
