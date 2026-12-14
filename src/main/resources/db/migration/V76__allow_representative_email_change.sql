-- Keep the contact row and historical OTP references. Each replacement issues a new proof binding.
ALTER TABLE user_reauthentication_emails ADD COLUMN proof_id UUID UNIQUE;
ALTER TABLE user_reauthentication_emails DROP CONSTRAINT user_reauthentication_emails_verification_source_check;
ALTER TABLE user_reauthentication_emails ADD CHECK (
    verification_source IN ('HISTORICAL_OTP','EMAIL_LOGIN_OTP','GOOGLE_EMAIL_OTP','LOCAL_TEST','CONTACT_CHANGE_OTP')
);

ALTER TABLE email_otp_limits DROP CONSTRAINT email_otp_limits_purpose_check;
ALTER TABLE email_otp_limits ADD CHECK (purpose IN ('LOGIN','REAUTH','CONTACT_ENROLL','CONTACT_CHANGE'));
ALTER TABLE email_otp_rate_limits DROP CONSTRAINT email_otp_rate_limits_purpose_check;
ALTER TABLE email_otp_rate_limits ADD CHECK (purpose IN ('LOGIN','REAUTH','CONTACT_ENROLL','CONTACT_CHANGE'));
ALTER TABLE email_otp_challenges DROP CONSTRAINT email_otp_challenges_purpose_check;
ALTER TABLE email_otp_challenges ADD CHECK (purpose IN ('LOGIN','REAUTH','CONTACT_ENROLL','CONTACT_CHANGE'));
ALTER TABLE email_otp_challenges DROP CONSTRAINT email_otp_reauth_binding_check;
ALTER TABLE email_otp_challenges ADD CONSTRAINT email_otp_reauth_binding_check CHECK (
    (purpose='LOGIN' AND reauth_user_id IS NULL AND reauth_identity_id IS NULL
        AND reauth_contact_id IS NULL AND retired_reauth_identity_id IS NULL)
    OR (purpose='REAUTH' AND reauth_user_id IS NOT NULL AND (
        (reauth_identity_id IS NOT NULL AND reauth_contact_id IS NULL AND retired_reauth_identity_id IS NULL)
        OR (reauth_identity_id IS NULL AND reauth_contact_id IS NOT NULL AND retired_reauth_identity_id IS NULL)
        OR (reauth_identity_id IS NULL AND reauth_contact_id IS NULL AND retired_reauth_identity_id IS NOT NULL)))
    OR (purpose='CONTACT_ENROLL' AND reauth_user_id IS NOT NULL AND reauth_contact_id IS NULL AND (
        (reauth_identity_id IS NOT NULL AND retired_reauth_identity_id IS NULL)
        OR (reauth_identity_id IS NULL AND retired_reauth_identity_id IS NOT NULL)))
    OR (purpose='CONTACT_CHANGE' AND reauth_user_id IS NOT NULL AND reauth_contact_id IS NOT NULL
        AND reauth_identity_id IS NULL AND retired_reauth_identity_id IS NULL)
);
