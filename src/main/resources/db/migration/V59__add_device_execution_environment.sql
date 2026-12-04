ALTER TABLE auth_device_sessions
    ADD COLUMN execution_environment TEXT
        CHECK (execution_environment IN ('BROWSER', 'STANDALONE'));
