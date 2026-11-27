ALTER TABLE appointments DROP CONSTRAINT appointment_status;
ALTER TABLE appointments ADD CONSTRAINT appointment_status
    CHECK (status IN ('BOOKED', 'CONFIRMED', 'COMPLETED', 'CANCELLED'));
