ALTER TABLE clinic_accounts
    ADD COLUMN email varchar(254),
    ADD COLUMN google_subject varchar(255),
    ALTER COLUMN password_hash DROP NOT NULL;

CREATE UNIQUE INDEX clinic_accounts_email_unique
    ON clinic_accounts (lower(email)) WHERE email IS NOT NULL;
CREATE UNIQUE INDEX clinic_accounts_google_subject_unique
    ON clinic_accounts (google_subject) WHERE google_subject IS NOT NULL;

CREATE TABLE clinic_password_reset_tokens (
    token_hash char(64) PRIMARY KEY,
    role varchar(12) NOT NULL,
    username varchar(80) NOT NULL,
    created_at timestamptz NOT NULL DEFAULT now(),
    expires_at timestamptz NOT NULL,
    used_at timestamptz,
    FOREIGN KEY (role, username) REFERENCES clinic_accounts (role, username) ON DELETE CASCADE
);
CREATE INDEX clinic_password_reset_account_created_idx
    ON clinic_password_reset_tokens (role, username, created_at);
