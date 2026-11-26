CREATE TABLE clinic_accounts (
    role varchar(12) NOT NULL CHECK (role IN ('SHOP', 'CUSTOMER')),
    username varchar(80) NOT NULL,
    password_hash varchar(120) NOT NULL,
    display_name varchar(120) NOT NULL,
    owner_id bigint UNIQUE REFERENCES owners (id) ON DELETE CASCADE,
    approved boolean NOT NULL,
    PRIMARY KEY (role, username),
    CHECK ((role = 'CUSTOMER' AND owner_id IS NOT NULL AND approved)
        OR (role = 'SHOP' AND owner_id IS NULL))
);
