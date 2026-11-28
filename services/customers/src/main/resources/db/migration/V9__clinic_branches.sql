ALTER TABLE clinic_accounts ADD COLUMN branch_address varchar(240);

CREATE TABLE IF NOT EXISTS public.clinic_branch_pets (
    source_pet_id bigint NOT NULL,
    workspace_key varchar(32) NOT NULL,
    branch_pet_id bigint NOT NULL,
    PRIMARY KEY (source_pet_id, workspace_key),
    UNIQUE (workspace_key, branch_pet_id)
);
