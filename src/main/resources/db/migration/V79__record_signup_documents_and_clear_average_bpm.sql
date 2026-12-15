CREATE TABLE account_signup_documents (
    user_id uuid PRIMARY KEY REFERENCES users(id) ON DELETE CASCADE,
    terms_version text NOT NULL,
    terms_agreed_at timestamptz NOT NULL,
    privacy_notice_version text NOT NULL,
    privacy_notified_at timestamptz NOT NULL
);

CREATE FUNCTION clear_average_bpm() RETURNS void LANGUAGE sql
SET search_path = pg_catalog, public AS $$
    UPDATE cardio_results SET average_bpm = NULL WHERE average_bpm IS NOT NULL;
    UPDATE record_change_events
    SET before_value = before_value #- ARRAY['result', 'averageBpm'],
        after_value = after_value #- ARRAY['result', 'averageBpm']
    WHERE record_kind = 'CARDIO'
      AND (before_value #> '{result,averageBpm}' IS NOT NULL OR after_value #> '{result,averageBpm}' IS NOT NULL);
$$;

SELECT clear_average_bpm();
