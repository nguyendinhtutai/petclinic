ALTER TABLE invoices ADD COLUMN pet_id bigint;
CREATE INDEX invoices_pet_created_idx ON invoices(pet_id, created_at);
