CREATE TABLE tenant_billing_policies
(
    tenant_billing_policy_id BIGSERIAL PRIMARY KEY,
    tenant_id                BIGINT      NOT NULL,
    effective_from_month     DATE        NOT NULL,
    rent_price               BIGINT      NOT NULL,
    maintenance_fee          BIGINT      NOT NULL DEFAULT 0,
    payment_day              INTEGER     NOT NULL,
    created_at               TIMESTAMP   NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at               TIMESTAMP   NOT NULL DEFAULT CURRENT_TIMESTAMP,
    deleted_at               TIMESTAMP,
    CONSTRAINT tenant_billing_policies_effective_from_month_first_day
        CHECK (effective_from_month = DATE_TRUNC('month', effective_from_month)::DATE),
    CONSTRAINT tenant_billing_policies_rent_price_positive CHECK (rent_price > 0),
    CONSTRAINT tenant_billing_policies_maintenance_fee_non_negative CHECK (maintenance_fee >= 0),
    CONSTRAINT tenant_billing_policies_payment_day_range CHECK (payment_day BETWEEN 1 AND 31)
);

CREATE UNIQUE INDEX ux_tenant_billing_policies_tenant_effective_from_month_active
    ON tenant_billing_policies (tenant_id, effective_from_month)
    WHERE deleted_at IS NULL;

CREATE INDEX ix_tenant_billing_policies_tenant_effective_from_month
    ON tenant_billing_policies (tenant_id, effective_from_month DESC);

INSERT INTO tenant_billing_policies
    (tenant_id, effective_from_month, rent_price, maintenance_fee, payment_day)
SELECT tenant_id,
       DATE_TRUNC('month', start_date)::DATE,
       rent_price,
       maintenance_fee,
       payment_day
FROM tenants;
