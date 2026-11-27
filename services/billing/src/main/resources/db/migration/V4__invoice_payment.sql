ALTER TABLE invoices ADD COLUMN paid boolean NOT NULL DEFAULT false;

CREATE TABLE payment_qr (
    id integer PRIMARY KEY CHECK (id = 1),
    image bytea NOT NULL
);

SELECT setval(pg_get_serial_sequence('service_prices', 'id'), COALESCE(MAX(id), 1), COUNT(*) > 0)
FROM service_prices;
