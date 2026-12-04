SET LOCAL lock_timeout = '5s';
SET LOCAL statement_timeout = '30s';

-- Anonymous Google requests do not know the subject until the callback.
-- A transactional singleton fences older login attempts without retaining deleted identities.
CREATE TABLE account_login_boundary (
    singleton BOOLEAN PRIMARY KEY CHECK (singleton),
    generation BIGINT NOT NULL CHECK (generation >= 0)
);
INSERT INTO account_login_boundary VALUES (TRUE, 0);

ALTER TABLE email_otp_challenges ADD COLUMN login_generation BIGINT NOT NULL DEFAULT 0
    CHECK (login_generation >= 0);

-- Existing credentials precede the first withdrawal. Creation and linking stamp new rows
-- under the same lock as the withdrawal boundary.
ALTER TABLE auth_identities ADD COLUMN login_generation BIGINT NOT NULL DEFAULT 0
    CHECK (login_generation >= 0);

CREATE INDEX email_otp_challenges_owner_index ON email_otp_challenges (reauth_user_id)
    WHERE reauth_user_id IS NOT NULL;
CREATE INDEX email_otp_challenges_login_recipient_index ON email_otp_challenges (recipient)
    WHERE purpose = 'LOGIN';
