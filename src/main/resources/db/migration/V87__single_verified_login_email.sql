-- Never pick a winner or transfer a credential. Resolve ambiguous owners before deployment.
DO $$
BEGIN
    IF EXISTS (SELECT FROM users u LEFT JOIN auth_identities i ON i.user_id=u.id
               GROUP BY u.id HAVING count(*) FILTER (WHERE provider='email') <> 1
                                OR count(*) FILTER (WHERE provider='google') > 1)
       OR EXISTS (SELECT FROM user_reauthentication_emails c JOIN auth_identities i USING(user_id)
                  WHERE i.provider='email' AND c.email_lookup<>i.subject)
       OR EXISTS (SELECT FROM user_reauthentication_emails GROUP BY email_lookup HAVING count(*)>1)
    THEN RAISE EXCEPTION 'V87 requires review of conflicting or missing login identities';
    END IF;
END $$;

ALTER TABLE auth_identities
    ADD UNIQUE (user_id,provider),
    ADD COLUMN proof_id UUID UNIQUE,
    ADD COLUMN masked_email TEXT,
    ADD COLUMN verified_at TIMESTAMPTZ,
    ADD COLUMN local_test BOOLEAN NOT NULL DEFAULT false;
-- One email even at commit after a direct DELETE or provider change.
ALTER TABLE users ADD COLUMN required_provider TEXT GENERATED ALWAYS AS ('email'::text) STORED,
    ADD CONSTRAINT users_login_email FOREIGN KEY (id,required_provider)
        REFERENCES auth_identities(user_id,provider) DEFERRABLE INITIALLY DEFERRED;

-- Copying proof metadata does not transfer a credential or change recovery ownership.
ALTER TABLE auth_identities DISABLE TRIGGER recovery_identity;
UPDATE auth_identities i SET proof_id=coalesce(c.proof_id,c.id),masked_email=c.masked_email,
    verified_at=c.verified_at,local_test=c.verification_source='LOCAL_TEST'
FROM user_reauthentication_emails c WHERE i.user_id=c.user_id AND i.provider='email';

ALTER TABLE auth_identities ENABLE TRIGGER recovery_identity;

ALTER TABLE email_otp_challenges DROP CONSTRAINT email_otp_challenges_reauth_user_id_reauth_contact_id_fkey;
UPDATE email_otp_challenges o SET reauth_contact_id=i.id,state=CASE WHEN o.state IN ('ACTIVE','PENDING') THEN 'REVOKED' ELSE o.state END
FROM auth_identities i WHERE o.reauth_user_id=i.user_id AND i.provider='email' AND o.reauth_contact_id IS NOT NULL;
ALTER TABLE email_otp_challenges ADD FOREIGN KEY (reauth_user_id,reauth_contact_id) REFERENCES auth_identities(user_id,id);
UPDATE email_otp_challenges SET state=CASE WHEN state IN ('ACTIVE','PENDING') THEN 'REVOKED' ELSE state END,
    retired_reauth_identity_id=reauth_identity_id,reauth_identity_id=NULL
WHERE purpose='CONTACT_ENROLL' AND reauth_identity_id IS NOT NULL;
DROP TABLE reauth_email_candidates, user_reauthentication_emails;

-- Only anonymous, short-lived, already verified OIDC attempts. No provider tokens.
CREATE TABLE google_signup_attempts (
    id UUID PRIMARY KEY,
    session_primary_id CHAR(36) UNIQUE NOT NULL REFERENCES spring_session(primary_id) ON DELETE CASCADE,
    subject TEXT NOT NULL,
    device_id UUID NOT NULL,
    login_generation BIGINT NOT NULL,
    terms_version TEXT NOT NULL, privacy_version TEXT NOT NULL, presented_at TIMESTAMPTZ NOT NULL,
    expires_at TIMESTAMPTZ NOT NULL,
    email_lookup TEXT, email_ciphertext BYTEA,
    owner_id UUID REFERENCES users(id) ON DELETE CASCADE,
    explicit_link BOOLEAN NOT NULL,
    CHECK ((email_lookup IS NULL)=(email_ciphertext IS NULL)),
    CHECK (NOT explicit_link OR owner_id IS NOT NULL)
);
