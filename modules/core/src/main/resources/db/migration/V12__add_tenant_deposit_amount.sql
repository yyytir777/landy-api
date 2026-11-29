ALTER TABLE tenants
    ADD COLUMN IF NOT EXISTS deposit_amount BIGINT NOT NULL DEFAULT 0;

ALTER TABLE tenants
    ADD CONSTRAINT tenants_deposit_amount_non_negative
        CHECK (deposit_amount >= 0);
