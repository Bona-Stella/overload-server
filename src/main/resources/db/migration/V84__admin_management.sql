ALTER TABLE users
    ADD COLUMN admin_role text NOT NULL DEFAULT 'USER' CHECK (admin_role IN ('USER','ADMIN','SUPER_ADMIN')),
    ADD COLUMN suspended boolean NOT NULL DEFAULT false,
    ADD COLUMN admin_version bigint NOT NULL DEFAULT 0 CHECK (admin_version >= 0),
    ADD CONSTRAINT reserved_account_admin_protection CHECK (
        id NOT IN ('3c395d21-a451-47af-88fe-6951aaa4c5d7','19ba717d-5187-4386-bdaa-89945b66be68')
        OR (admin_role='USER' AND NOT suspended)),
    ADD CONSTRAINT active_operator CHECK (admin_role='USER' OR NOT suspended);
CREATE INDEX users_admin_role ON users(admin_role) WHERE admin_role <> 'USER';
CREATE INDEX users_admin_listing ON users(created_at DESC,id);
ALTER TABLE auth_device_sessions ADD COLUMN admin_scope boolean NOT NULL DEFAULT false;

-- The external authentication revision also fences restored access-control state.
CREATE FUNCTION recovery_admin_change() RETURNS trigger
LANGUAGE plpgsql SET search_path = pg_catalog, public AS $$
BEGIN
    IF NEW.admin_role IS DISTINCT FROM OLD.admin_role OR NEW.suspended IS DISTINCT FROM OLD.suspended THEN
        NEW.recovery_auth_version := gen_random_uuid();
        PERFORM recovery_stage(NEW.id, 'AUTH', NEW.recovery_auth_version, NULL);
    END IF;
    RETURN NEW;
END;
$$;
CREATE TRIGGER recovery_admin_access BEFORE UPDATE OF admin_role,suspended ON users
    FOR EACH ROW EXECUTE FUNCTION recovery_admin_change();

ALTER TABLE notices ADD COLUMN ever_published boolean NOT NULL DEFAULT false;
UPDATE notices SET ever_published=true WHERE status='PUBLISHED';

CREATE TABLE admin_activity (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    actor_id uuid NOT NULL,
    target_id uuid,
    occurred_at timestamptz NOT NULL DEFAULT clock_timestamp(),
    client_address inet,
    action text NOT NULL,
    result text NOT NULL CHECK (result IN ('SUCCESS','FAILED','DENIED','ACCEPTED')),
    request_id uuid NOT NULL,
    reason text,
    before_value text,
    after_value text
);
CREATE INDEX admin_activity_actor_time ON admin_activity(actor_id, occurred_at DESC,id);
CREATE INDEX admin_activity_time ON admin_activity(occurred_at DESC,id);
CREATE INDEX admin_activity_target ON admin_activity(target_id,occurred_at DESC);

CREATE TABLE admin_invitation (
    request_id uuid PRIMARY KEY,
    actor_id uuid NOT NULL,
    email_lookup text NOT NULL,
    created_at timestamptz NOT NULL DEFAULT clock_timestamp(),
    result text NOT NULL CHECK (result IN ('PENDING','ACCEPTED','FAILED'))
);
CREATE INDEX admin_invitation_recipient ON admin_invitation(email_lookup,created_at DESC);

CREATE TABLE admin_delete_receipt (
    request_id uuid PRIMARY KEY,
    actor_id uuid NOT NULL,
    target_id uuid NOT NULL,
    expected_generation bigint NOT NULL,
    expected_version bigint NOT NULL,
    created_at timestamptz NOT NULL DEFAULT clock_timestamp()
);
