ALTER TABLE user_reauthentication_emails
    DROP CONSTRAINT user_reauthentication_emails_verification_source_check,
    ADD CONSTRAINT user_reauthentication_emails_verification_source_check
        CHECK (verification_source IN ('HISTORICAL_OTP', 'EMAIL_LOGIN_OTP', 'GOOGLE_EMAIL_OTP', 'LOCAL_TEST'));
