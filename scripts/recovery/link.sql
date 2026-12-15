\getenv guard_host RECOVERY_GUARD_HOST
\getenv guard_db RECOVERY_GUARD_DB
\getenv guard_password RECOVERY_LINK_PASSWORD
\getenv guard_tls RECOVERY_GUARD_SSLMODE
BEGIN;
CREATE SCHEMA recovery_link;
CREATE EXTENSION dblink WITH SCHEMA recovery_link;
CREATE SERVER overload_recovery_control FOREIGN DATA WRAPPER dblink_fdw OPTIONS (
    host :'guard_host', dbname :'guard_db', connect_timeout '3', sslmode :'guard_tls',
    options '-c statement_timeout=4000'
);
CREATE USER MAPPING FOR CURRENT_USER SERVER overload_recovery_control
    OPTIONS (user 'overload_recovery_link', password :'guard_password');
COMMIT;
