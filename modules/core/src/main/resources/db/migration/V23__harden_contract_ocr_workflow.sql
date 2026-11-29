ALTER TABLE contract_ocr_attempts
    ADD COLUMN invocation_id VARCHAR(128),
    ADD COLUMN claimed_at TIMESTAMP(6);

ALTER TABLE contract_ocr_attempts
    DROP CONSTRAINT ck_contract_ocr_attempts_status;

ALTER TABLE contract_ocr_attempts
    ADD CONSTRAINT ck_contract_ocr_attempts_status
        CHECK (status IN ('QUEUED', 'DISPATCHED', 'PROCESSING', 'FINALIZING', 'SUCCEEDED', 'FAILED'));

ALTER TABLE contract_ocr_documents
    DROP CONSTRAINT ck_contract_ocr_documents_attempt_status;

ALTER TABLE contract_ocr_documents
    ADD CONSTRAINT ck_contract_ocr_documents_attempt_status
        CHECK (current_attempt_status IN (
            'QUEUED',
            'DISPATCHED',
            'PROCESSING',
            'FINALIZING',
            'SUCCEEDED',
            'FAILED'
        ));

ALTER TABLE contract_ocr_idempotency_receipts
    DROP CONSTRAINT ux_contract_ocr_idempotency_scope_key;

CREATE UNIQUE INDEX ux_contract_ocr_idempotency_scope_key
    ON contract_ocr_idempotency_receipts (scope, user_id, idempotency_key_hash)
    WHERE deleted_at IS NULL;

CREATE TABLE contract_ocr_capacity_gate (
    capacity_gate_id BIGINT PRIMARY KEY,
    row_version BIGINT NOT NULL DEFAULT 0,
    created_at TIMESTAMP(6) NOT NULL,
    updated_at TIMESTAMP(6) NOT NULL,
    deleted_at TIMESTAMP(6)
);

INSERT INTO contract_ocr_capacity_gate (
    capacity_gate_id,
    row_version,
    created_at,
    updated_at
) VALUES (1, 0, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP);

CREATE TABLE contract_ocr_storage_outbox (
    contract_ocr_storage_outbox_id BIGSERIAL PRIMARY KEY,
    operation_key VARCHAR(200) NOT NULL,
    operation_type VARCHAR(50) NOT NULL
        CONSTRAINT ck_contract_ocr_storage_outbox_type
            CHECK (operation_type IN ('PROMOTE_ARTIFACTS', 'PURGE_PREFIX')),
    status VARCHAR(50) NOT NULL
        CONSTRAINT ck_contract_ocr_storage_outbox_status
            CHECK (status IN ('PENDING', 'PROCESSING', 'FAILED', 'SUCCEEDED')),
    job_public_id UUID,
    document_public_id UUID NOT NULL,
    attempt_public_id UUID,
    payload_json TEXT NOT NULL,
    available_at TIMESTAMP(6) NOT NULL,
    attempts INTEGER NOT NULL DEFAULT 0,
    last_attempted_at TIMESTAMP(6),
    completed_at TIMESTAMP(6),
    last_error_code VARCHAR(100),
    last_error_message VARCHAR(500),
    created_at TIMESTAMP(6) NOT NULL,
    updated_at TIMESTAMP(6) NOT NULL,
    deleted_at TIMESTAMP(6),
    CONSTRAINT ux_contract_ocr_storage_outbox_operation_key UNIQUE (operation_key)
);

CREATE INDEX ix_contract_ocr_storage_outbox_ready
    ON contract_ocr_storage_outbox (status, available_at, created_at)
    WHERE deleted_at IS NULL;

CREATE INDEX ix_contract_ocr_storage_outbox_attempt
    ON contract_ocr_storage_outbox (attempt_public_id)
    WHERE attempt_public_id IS NOT NULL AND deleted_at IS NULL;

CREATE INDEX ix_contract_ocr_jobs_active_scope
    ON contract_ocr_jobs (user_id, status, expires_at, updated_at DESC)
    WHERE deleted_at IS NULL;

CREATE INDEX ix_contract_ocr_documents_active_scope
    ON contract_ocr_documents (job_public_id, decision_status, analysis_status)
    WHERE deleted_at IS NULL;
