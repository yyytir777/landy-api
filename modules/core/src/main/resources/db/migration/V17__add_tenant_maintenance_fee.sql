ALTER TABLE tenants
    ADD COLUMN IF NOT EXISTS maintenance_fee BIGINT NOT NULL DEFAULT 0;

ALTER TABLE tenants
    ADD CONSTRAINT tenants_maintenance_fee_non_negative CHECK (maintenance_fee >= 0);
