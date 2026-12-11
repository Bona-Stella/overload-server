-- Existing plaintext data must never be silently dropped or relabelled as ciphertext.
DO $$
BEGIN
    IF EXISTS (SELECT FROM auth_identities WHERE provider = 'email')
        OR EXISTS (SELECT FROM user_reauthentication_emails)
        OR EXISTS (SELECT FROM reauth_email_candidates)
        OR EXISTS (SELECT FROM email_otp_limits)
        OR EXISTS (SELECT FROM email_otp_rate_limits) THEN
        RAISE EXCEPTION 'V72 requires a database without legacy email authentication data';
    END IF;
END
$$;

ALTER TABLE auth_identities ADD COLUMN email_ciphertext BYTEA;
ALTER TABLE auth_identities ADD CONSTRAINT auth_identities_email_storage_check CHECK (
    (provider = 'email' AND email_ciphertext IS NOT NULL AND subject ~ '^[0-9a-f]{64}$')
    OR (provider <> 'email' AND email_ciphertext IS NULL)
);

ALTER TABLE user_reauthentication_emails DROP COLUMN email,
    ADD COLUMN email_ciphertext BYTEA NOT NULL,
    ADD COLUMN email_lookup TEXT NOT NULL CHECK (email_lookup ~ '^[0-9a-f]{64}$'),
    ADD COLUMN masked_email TEXT NOT NULL;
ALTER TABLE reauth_email_candidates DROP COLUMN email,
    ADD COLUMN email_ciphertext BYTEA NOT NULL,
    ADD COLUMN email_lookup TEXT NOT NULL CHECK (email_lookup ~ '^[0-9a-f]{64}$'),
    ADD COLUMN masked_email TEXT NOT NULL;

-- The existing (email_key, purpose, id) index covers the keyed LOGIN lookup.
ALTER TABLE email_otp_challenges DROP COLUMN recipient;

CREATE TABLE email_key_configuration (
    singleton BOOLEAN PRIMARY KEY DEFAULT TRUE CHECK (singleton),
    key_check BYTEA NOT NULL
);
