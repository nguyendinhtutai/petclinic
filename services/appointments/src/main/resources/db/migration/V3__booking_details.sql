ALTER TABLE appointments
    ADD COLUMN owner_name varchar(120),
    ADD COLUMN contact_phone varchar(32),
    ADD COLUMN pet_breed varchar(120),
    ADD COLUMN specialty varchar(120),
    ADD COLUMN pet_condition varchar(1000);
