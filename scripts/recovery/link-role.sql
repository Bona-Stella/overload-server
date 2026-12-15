\getenv guard_password RECOVERY_LINK_PASSWORD
BEGIN;
CREATE ROLE overload_recovery_link LOGIN PASSWORD :'guard_password';
GRANT USAGE ON SCHEMA recovery_guard TO overload_recovery_link;
GRANT EXECUTE ON FUNCTION recovery_guard.permits(uuid), recovery_guard.pending(uuid) TO overload_recovery_link;
GRANT EXECUTE ON PROCEDURE recovery_guard.stage(uuid, uuid, uuid, text, bigint, xid8),
    recovery_guard.settle(uuid, uuid, text) TO overload_recovery_link;
COMMIT;
