CREATE TABLE contract_ocr_tenant_registration_receipts (
    contract_ocr_tenant_registration_receipt_id BIGSERIAL PRIMARY KEY,
    document_public_id UUID NOT NULL,
    user_id BIGINT NOT NULL,
    idempotency_key_hash VARCHAR(64) NOT NULL,
    payload_hash VARCHAR(64) NOT NULL,
    tenant_id BIGINT NOT NULL,
    created_at TIMESTAMP NOT NULL,
    updated_at TIMESTAMP NOT NULL,
    deleted_at TIMESTAMP,
    CONSTRAINT ux_contract_ocr_tenant_registration_document
        UNIQUE (user_id, document_public_id)
);

CREATE INDEX ix_contract_ocr_tenant_registration_tenant
    ON contract_ocr_tenant_registration_receipts (tenant_id);
