SET LOCAL lock_timeout = '5s';
SET LOCAL statement_timeout = '30s';

-- The period end date stays inside its exercise window. A delayed close still protects every
-- full local day that elapsed while the period was active.
CREATE OR REPLACE FUNCTION deload_stopped_through(p deload_periods) RETURNS DATE LANGUAGE sql STABLE AS $$
    SELECT CASE WHEN (p).end_reason IN ('AUTOMATIC_COMPLETION', 'USER_CANCELLED')
        THEN greatest((p).closed_date, ((p).updated_at AT TIME ZONE (p).time_zone)::date - 1)
        ELSE (p).closed_date END
$$;
