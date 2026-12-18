CREATE TABLE admin_demo_reset (
    request_id uuid PRIMARY KEY,
    actor_id uuid NOT NULL,
    expected_generation bigint NOT NULL CHECK (expected_generation >= 0),
    reason text NOT NULL,
    requested_at timestamptz NOT NULL DEFAULT clock_timestamp(),
    completed_at timestamptz,
    result text NOT NULL DEFAULT 'PENDING' CHECK (result IN ('PENDING','SUCCESS','FAILED','STALE')),
    applied_generation bigint
);
CREATE UNIQUE INDEX admin_demo_single_pending ON admin_demo_reset ((true)) WHERE result='PENDING';

-- Once an actual publication has occurred, the notice cannot become a deletable draft.
CREATE FUNCTION remember_notice_publication() RETURNS trigger
LANGUAGE plpgsql SET search_path=pg_catalog,public AS $$
BEGIN
    IF TG_OP='UPDATE' THEN
        NEW.ever_published := OLD.ever_published OR
            (OLD.status='PUBLISHED' AND OLD.published_at<=statement_timestamp());
    END IF;
    NEW.ever_published := NEW.ever_published OR
        (NEW.status='PUBLISHED' AND NEW.published_at<=statement_timestamp());
    RETURN NEW;
END;
$$;
CREATE TRIGGER notice_publication_history BEFORE INSERT OR UPDATE ON notices
    FOR EACH ROW EXECUTE FUNCTION remember_notice_publication();

CREATE TABLE admin_demo_worker (
    singleton boolean PRIMARY KEY DEFAULT true CHECK(singleton),
    checked_at timestamptz NOT NULL,
    result text NOT NULL CHECK(result IN ('SUCCESS','FAILED'))
);
