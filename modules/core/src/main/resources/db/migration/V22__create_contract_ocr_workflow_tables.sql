CREATE TABLE contract_ocr_jobs (
    contract_ocr_job_id BIGSERIAL PRIMARY KEY,
    job_public_id UUID NOT NULL,
    user_id BIGINT NOT NULL,
    property_id BIGINT NOT NULL,
    status VARCHAR(50) NOT NULL
        CONSTRAINT ck_contract_ocr_jobs_status
            CHECK (status IN ('UPLOADING', 'PROCESSING', 'COMPLETED')),
    expires_at TIMESTAMP(6) NOT NULL,
    committed_at TIMESTAMP(6),
    completed_at TIMESTAMP(6),
    row_version BIGINT NOT NULL DEFAULT 0,
    created_at TIMESTAMP(6) NOT NULL,
    updated_at TIMESTAMP(6) NOT NULL,
    deleted_at TIMESTAMP(6),
    CONSTRAINT ux_contract_ocr_jobs_public_id UNIQUE (job_public_id)
);

CREATE INDEX ix_contract_ocr_jobs_user_updated
    ON contract_ocr_jobs (user_id, updated_at DESC)
    WHERE deleted_at IS NULL;

CREATE TABLE contract_ocr_documents (
    contract_ocr_document_id BIGSERIAL PRIMARY KEY,
    document_public_id UUID NOT NULL,
    job_public_id UUID NOT NULL,
    user_id BIGINT NOT NULL,
    property_id BIGINT NOT NULL,
    document_index INTEGER NOT NULL,
    analysis_status VARCHAR(50) NOT NULL
        CONSTRAINT ck_contract_ocr_documents_analysis_status
            CHECK (analysis_status IN (
                'UPLOADING',
                'QUEUED',
                'PROCESSING',
                'OCR_PROCESSING',
                'LLM_PROCESSING',
                'STORING',
                'REVIEW_REQUIRED',
                'RETRYABLE_FAILED',
                'FINAL_FAILED'
            )),
    analysis_stage VARCHAR(50)
        CONSTRAINT ck_contract_ocr_documents_analysis_stage
            CHECK (analysis_stage IN ('ANALYSIS', 'OCR', 'LLM', 'STORAGE')),
    decision_status VARCHAR(50) NOT NULL
        CONSTRAINT ck_contract_ocr_documents_decision_status
            CHECK (decision_status IN ('PENDING', 'REGISTERED', 'DISCARDED')),
    current_attempt_public_id UUID,
    current_attempt_status VARCHAR(50)
        CONSTRAINT ck_contract_ocr_documents_attempt_status
            CHECK (current_attempt_status IN ('QUEUED', 'DISPATCHED', 'PROCESSING', 'SUCCEEDED', 'FAILED')),
    tenant_id BIGINT,
    retry_available_at TIMESTAMP(6),
    error_type VARCHAR(80),
    error_retryable BOOLEAN,
    stored_document_status VARCHAR(50)
        CONSTRAINT ck_contract_ocr_documents_stored_document_status
            CHECK (stored_document_status IN ('STORING', 'ACTIVE', 'DELETING')),
    draft_revision INTEGER NOT NULL DEFAULT 0,
    warning_count INTEGER NOT NULL DEFAULT 0,
    row_version BIGINT NOT NULL DEFAULT 0,
    created_at TIMESTAMP(6) NOT NULL,
    updated_at TIMESTAMP(6) NOT NULL,
    deleted_at TIMESTAMP(6),
    CONSTRAINT ux_contract_ocr_documents_public_id UNIQUE (document_public_id),
    CONSTRAINT ux_contract_ocr_documents_job_index UNIQUE (job_public_id, document_index),
    CONSTRAINT ck_contract_ocr_documents_draft_revision CHECK (draft_revision >= 0),
    CONSTRAINT ck_contract_ocr_documents_warning_count CHECK (warning_count BETWEEN 0 AND 20)
);

CREATE INDEX ix_contract_ocr_documents_job
    ON contract_ocr_documents (job_public_id, document_index)
    WHERE deleted_at IS NULL;

CREATE INDEX ix_contract_ocr_documents_attempt
    ON contract_ocr_documents (current_attempt_public_id)
    WHERE current_attempt_public_id IS NOT NULL AND deleted_at IS NULL;

CREATE TABLE contract_ocr_sources (
    contract_ocr_source_id BIGSERIAL PRIMARY KEY,
    source_public_id UUID NOT NULL,
    document_public_id UUID NOT NULL,
    job_public_id UUID NOT NULL,
    user_id BIGINT NOT NULL,
    source_index INTEGER NOT NULL,
    status VARCHAR(50) NOT NULL
        CONSTRAINT ck_contract_ocr_sources_status
            CHECK (status IN ('AWAITING_UPLOAD', 'UPLOADED', 'COMMITTED')),
    object_key VARCHAR(1024) NOT NULL,
    object_version_id VARCHAR(1024),
    checksum_sha256 VARCHAR(128) NOT NULL,
    content_type VARCHAR(100) NOT NULL,
    content_length BIGINT NOT NULL,
    created_at TIMESTAMP(6) NOT NULL,
    updated_at TIMESTAMP(6) NOT NULL,
    deleted_at TIMESTAMP(6),
    CONSTRAINT ux_contract_ocr_sources_public_id UNIQUE (source_public_id),
    CONSTRAINT ux_contract_ocr_sources_document_index UNIQUE (document_public_id, source_index)
);

CREATE INDEX ix_contract_ocr_sources_job
    ON contract_ocr_sources (job_public_id, source_index)
    WHERE deleted_at IS NULL;

CREATE INDEX ix_contract_ocr_sources_document
    ON contract_ocr_sources (document_public_id, source_index)
    WHERE deleted_at IS NULL;

CREATE TABLE contract_ocr_attempts (
    contract_ocr_attempt_id BIGSERIAL PRIMARY KEY,
    attempt_public_id UUID NOT NULL,
    document_public_id UUID NOT NULL,
    job_public_id UUID NOT NULL,
    user_id BIGINT NOT NULL,
    stage VARCHAR(50) NOT NULL
        CONSTRAINT ck_contract_ocr_attempts_stage
            CHECK (stage IN ('ANALYSIS', 'OCR', 'LLM', 'STORAGE')),
    status VARCHAR(50) NOT NULL
        CONSTRAINT ck_contract_ocr_attempts_status
            CHECK (status IN ('QUEUED', 'DISPATCHED', 'PROCESSING', 'SUCCEEDED', 'FAILED')),
    deadline_at TIMESTAMP(6),
    started_at TIMESTAMP(6),
    completed_at TIMESTAMP(6),
    failure_type VARCHAR(80),
    retryable BOOLEAN,
    retry_count INTEGER NOT NULL DEFAULT 0,
    created_at TIMESTAMP(6) NOT NULL,
    updated_at TIMESTAMP(6) NOT NULL,
    deleted_at TIMESTAMP(6),
    CONSTRAINT ux_contract_ocr_attempts_public_id UNIQUE (attempt_public_id)
);

CREATE INDEX ix_contract_ocr_attempts_document_created
    ON contract_ocr_attempts (document_public_id, created_at DESC)
    WHERE deleted_at IS NULL;

CREATE INDEX ix_contract_ocr_attempts_deadline
    ON contract_ocr_attempts (status, deadline_at)
    WHERE deleted_at IS NULL;

CREATE TABLE contract_ocr_outbox (
    contract_ocr_outbox_event_id BIGSERIAL PRIMARY KEY,
    event_type VARCHAR(80) NOT NULL
        CONSTRAINT ck_contract_ocr_outbox_event_type
            CHECK (event_type IN ('ANALYZE_CONTRACT')),
    status VARCHAR(50) NOT NULL
        CONSTRAINT ck_contract_ocr_outbox_status
            CHECK (status IN ('PENDING', 'SENDING', 'SENT', 'FAILED', 'SKIPPED')),
    job_public_id UUID NOT NULL,
    document_public_id UUID NOT NULL,
    attempt_public_id UUID NOT NULL,
    payload_json TEXT NOT NULL,
    available_at TIMESTAMP(6) NOT NULL,
    attempts INTEGER NOT NULL DEFAULT 0,
    last_attempted_at TIMESTAMP(6),
    sent_at TIMESTAMP(6),
    last_error_code VARCHAR(100),
    last_error_message VARCHAR(500),
    created_at TIMESTAMP(6) NOT NULL,
    updated_at TIMESTAMP(6) NOT NULL,
    deleted_at TIMESTAMP(6)
);

CREATE INDEX ix_contract_ocr_outbox_ready
    ON contract_ocr_outbox (status, available_at, created_at)
    WHERE deleted_at IS NULL;

CREATE UNIQUE INDEX ux_contract_ocr_outbox_attempt_event
    ON contract_ocr_outbox (attempt_public_id, event_type)
    WHERE deleted_at IS NULL;

CREATE TABLE contract_ocr_idempotency_receipts (
    contract_ocr_idempotency_receipt_id BIGSERIAL PRIMARY KEY,
    scope VARCHAR(80) NOT NULL,
    user_id BIGINT NOT NULL,
    resource_public_id UUID NOT NULL,
    idempotency_key_hash VARCHAR(128) NOT NULL,
    payload_hash VARCHAR(128) NOT NULL,
    response_resource_public_id UUID,
    expires_at TIMESTAMP(6) NOT NULL,
    created_at TIMESTAMP(6) NOT NULL,
    updated_at TIMESTAMP(6) NOT NULL,
    deleted_at TIMESTAMP(6),
    CONSTRAINT ux_contract_ocr_idempotency_scope_key
        UNIQUE (scope, user_id, resource_public_id, idempotency_key_hash)
);

CREATE INDEX ix_contract_ocr_idempotency_expires
    ON contract_ocr_idempotency_receipts (expires_at)
    WHERE deleted_at IS NULL;
