ALTER TABLE clinic_accounts ADD COLUMN phone varchar(32);
ALTER TABLE clinic_accounts ADD COLUMN workspace_key varchar(32);
UPDATE clinic_accounts SET workspace_key = replace(gen_random_uuid()::text, '-', '') WHERE role = 'SHOP';
CREATE UNIQUE INDEX clinic_accounts_workspace_unique ON clinic_accounts (workspace_key);
