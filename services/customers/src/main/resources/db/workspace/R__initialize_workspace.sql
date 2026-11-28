CREATE TABLE IF NOT EXISTS workspace_seed_cleanup (completed boolean PRIMARY KEY);
DO $$
BEGIN
    IF NOT EXISTS (SELECT 1 FROM workspace_seed_cleanup) THEN
        DELETE FROM pets;
        DELETE FROM owners;
        INSERT INTO workspace_seed_cleanup VALUES (true);
    END IF;
END $$;
