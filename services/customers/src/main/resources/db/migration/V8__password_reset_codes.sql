ALTER TABLE clinic_password_reset_tokens
    ADD COLUMN code_hash char(64),
    ADD COLUMN failed_attempts integer NOT NULL DEFAULT 0;
