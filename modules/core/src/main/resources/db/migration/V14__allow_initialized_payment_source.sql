ALTER TABLE payments
    DROP CONSTRAINT IF EXISTS payments_payment_source_check;

ALTER TABLE payments
    ADD CONSTRAINT payments_payment_source_check
        CHECK (payment_source IN ('MANUAL', 'BANK_AUTO', 'INITIALIZED'));
