-- Run once, in the dedicated recovery-control database.
BEGIN;
CREATE SCHEMA recovery_guard;
CREATE TABLE recovery_guard.state (
    singleton boolean PRIMARY KEY DEFAULT true CHECK (singleton),
    token uuid NOT NULL UNIQUE,
    job uuid,
    target text,
    prepared boolean NOT NULL DEFAULT false,
    open boolean NOT NULL DEFAULT false,
    event_count bigint NOT NULL DEFAULT 0,
    generation_floor bigint NOT NULL DEFAULT 0,
    CHECK (NOT open OR job IS NULL)
);
INSERT INTO recovery_guard.state(token) VALUES (gen_random_uuid());
CREATE TABLE recovery_guard.events (
    number bigint PRIMARY KEY,
    event_id uuid NOT NULL UNIQUE,
    token uuid NOT NULL,
    owner uuid NOT NULL,
    operation text NOT NULL CHECK (operation IN ('AUTH', 'RESET', 'WITHDRAW')),
    generation bigint CHECK (generation > 0),
    local_xid xid8,
    outcome text NOT NULL CHECK (outcome IN ('PENDING', 'COMMITTED', 'ABORTED')),
    CHECK ((operation = 'RESET') = (generation IS NOT NULL))
);
CREATE INDEX recovery_events_pending ON recovery_guard.events(token) WHERE outcome = 'PENDING';
CREATE TABLE recovery_guard.backups (
    id uuid PRIMARY KEY,
    token uuid NOT NULL,
    stored_at timestamptz NOT NULL DEFAULT clock_timestamp(),
    digest text NOT NULL CHECK (digest ~ '^[0-9a-f]{64}$'),
    event_count bigint NOT NULL
);

CREATE FUNCTION recovery_guard.permits(p_token uuid) RETURNS boolean
LANGUAGE sql STABLE SECURITY DEFINER SET search_path = pg_catalog, recovery_guard AS $$
    SELECT EXISTS (SELECT FROM state WHERE open AND token = p_token)
$$;
CREATE PROCEDURE recovery_guard.stage(p_token uuid, p_owner uuid, p_event uuid, p_operation text, p_generation bigint, p_xid xid8)
LANGUAGE plpgsql SECURITY DEFINER SET search_path = pg_catalog, recovery_guard SET synchronous_commit = on AS $$
DECLARE next_number bigint;
BEGIN
    UPDATE state SET event_count = event_count + 1,
        generation_floor = greatest(generation_floor, p_generation)
    WHERE open AND token = p_token RETURNING event_count INTO next_number;
    IF NOT FOUND THEN RAISE EXCEPTION 'Recovery source is closed'; END IF;
    INSERT INTO events VALUES (next_number, p_event, p_token, p_owner, p_operation, p_generation, p_xid, 'PENDING');
END;
$$;
CREATE FUNCTION recovery_guard.pending(p_token uuid) RETURNS TABLE(event_id uuid, local_xid xid8)
LANGUAGE sql STABLE SECURITY DEFINER SET search_path = pg_catalog, recovery_guard AS $$
    SELECT e.event_id, e.local_xid FROM events e JOIN state s ON s.token = e.token
    WHERE e.token = p_token AND e.outcome = 'PENDING' ORDER BY e.number LIMIT 500
$$;
CREATE PROCEDURE recovery_guard.settle(p_token uuid, p_event uuid, p_outcome text)
LANGUAGE plpgsql SECURITY DEFINER SET search_path = pg_catalog, recovery_guard SET synchronous_commit = on AS $$
BEGIN
    IF p_outcome NOT IN ('COMMITTED', 'ABORTED') THEN RAISE EXCEPTION 'Invalid recovery outcome'; END IF;
    PERFORM 1 FROM state WHERE token = p_token FOR SHARE;
    IF NOT FOUND THEN RAISE EXCEPTION 'Recovery source is no longer current'; END IF;
    UPDATE events SET outcome = p_outcome, local_xid = NULL
    WHERE token = p_token AND event_id = p_event AND outcome = 'PENDING';
END;
$$;
CREATE FUNCTION recovery_guard.verify_history() RETURNS void
LANGUAGE plpgsql SET search_path = pg_catalog, recovery_guard AS $$
DECLARE expected bigint;
BEGIN
    SELECT event_count INTO STRICT expected FROM state;
    IF (SELECT count(*) = expected AND coalesce(min(number), 1) = 1
        AND coalesce(max(number), 0) = expected FROM events) IS DISTINCT FROM true THEN
        RAISE EXCEPTION 'Recovery history is incomplete';
    END IF;
    IF EXISTS (SELECT FROM events WHERE outcome = 'PENDING') THEN
        RAISE EXCEPTION 'Recovery history has unresolved transactions';
    END IF;
END;
$$;
REVOKE ALL ON SCHEMA recovery_guard FROM PUBLIC;
REVOKE ALL ON ALL FUNCTIONS IN SCHEMA recovery_guard FROM PUBLIC;
REVOKE ALL ON PROCEDURE recovery_guard.stage(uuid, uuid, uuid, text, bigint, xid8) FROM PUBLIC;
REVOKE ALL ON PROCEDURE recovery_guard.settle(uuid, uuid, text) FROM PUBLIC;
COMMIT;

