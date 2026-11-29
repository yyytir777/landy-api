CREATE TABLE contract_ocr_stored_documents (
    contract_ocr_stored_document_id BIGSERIAL PRIMARY KEY,
    document_public_id UUID NOT NULL,
    user_id BIGINT NOT NULL,
    property_id BIGINT NOT NULL,
    s3_prefix VARCHAR(1024) NOT NULL,
    status VARCHAR(20) NOT NULL,
    draft_key VARCHAR(1024),
    draft_version_id VARCHAR(1024),
    draft_checksum_sha256 VARCHAR(44),
    draft_revision INTEGER NOT NULL DEFAULT 0,
    warning_count INTEGER NOT NULL DEFAULT 0,
    created_at TIMESTAMP NOT NULL,
    updated_at TIMESTAMP NOT NULL,
    deleted_at TIMESTAMP,
    CONSTRAINT ux_contract_ocr_stored_documents_public_id UNIQUE (document_public_id),
    CONSTRAINT ck_contract_ocr_stored_documents_status
        CHECK (status IN ('STORING', 'ACTIVE', 'DELETING')),
    CONSTRAINT ck_contract_ocr_stored_documents_draft_revision
        CHECK (draft_revision >= 0),
    CONSTRAINT ck_contract_ocr_stored_documents_warning_count
        CHECK (warning_count BETWEEN 0 AND 20)
);

CREATE INDEX ix_contract_ocr_stored_documents_user_created
    ON contract_ocr_stored_documents (user_id, created_at DESC)
    WHERE deleted_at IS NULL;

CREATE INDEX ix_contract_ocr_stored_documents_user_property_created
    ON contract_ocr_stored_documents (user_id, property_id, created_at DESC)
    WHERE deleted_at IS NULL;
