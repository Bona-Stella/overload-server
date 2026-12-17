BEGIN;
ALTER TABLE recovery_guard.events ADD COLUMN IF NOT EXISTS record_id uuid;
ALTER TABLE recovery_guard.events DROP CONSTRAINT IF EXISTS events_operation_check;
ALTER TABLE recovery_guard.events ADD CONSTRAINT events_operation_check CHECK (
    (operation IN ('AUTH','RESET','WITHDRAW') AND record_id IS NULL) OR
    (operation IN ('ERASE_SET','ERASE_CARDIO','ERASE_SESSION') AND record_id IS NOT NULL)
);

CREATE OR REPLACE PROCEDURE recovery_guard.stage_erasure(p_token uuid, p_owner uuid, p_event uuid,
    p_operation text, p_record uuid, p_xid xid8)
LANGUAGE plpgsql SECURITY DEFINER SET search_path = pg_catalog, recovery_guard SET synchronous_commit = on AS $$
DECLARE next_number bigint;
BEGIN
    IF p_operation NOT IN ('ERASE_SET','ERASE_CARDIO','ERASE_SESSION') OR p_record IS NULL THEN
        RAISE EXCEPTION 'Invalid recovery erasure';
    END IF;
    UPDATE state SET event_count = event_count + 1 WHERE open AND token = p_token RETURNING event_count INTO next_number;
    IF NOT FOUND THEN RAISE EXCEPTION 'Recovery source is closed'; END IF;
    INSERT INTO events(number,event_id,token,owner,operation,generation,local_xid,outcome,record_id)
      VALUES(next_number,p_event,p_token,p_owner,p_operation,NULL,p_xid,'PENDING',p_record);
END;
$$;
REVOKE ALL ON PROCEDURE recovery_guard.stage_erasure(uuid,uuid,uuid,text,uuid,xid8) FROM PUBLIC;
GRANT EXECUTE ON PROCEDURE recovery_guard.stage_erasure(uuid,uuid,uuid,text,uuid,xid8) TO overload_recovery_link;
COMMIT;
