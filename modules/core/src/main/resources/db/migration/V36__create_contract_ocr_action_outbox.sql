-- 계약서 결과 푸시도 공용 notification outbox에서 재시도할 수 있도록
-- 생성 시점의 data payload를 선택적으로 스냅샷한다.
ALTER TABLE notification_outbox
    ADD COLUMN payload_json TEXT;

-- S3 보관 작업과 분리된 계약서 후속 액션 outbox.
-- 기존 storage outbox의 operation_type enum을 확장하지 않아 롤링 중 구버전 서버가
-- 알 수 없는 enum row를 읽는 문제를 피한다.
CREATE TABLE contract_ocr_action_outbox (
    contract_ocr_action_outbox_id BIGSERIAL PRIMARY KEY,
    operation_key VARCHAR(200) NOT NULL,
    operation_type VARCHAR(50) NOT NULL
        CONSTRAINT ck_contract_ocr_action_outbox_type
            CHECK (operation_type IN ('AUTO_REGISTER')),
    status VARCHAR(50) NOT NULL
        CONSTRAINT ck_contract_ocr_action_outbox_status
            CHECK (status IN ('PENDING', 'PROCESSING', 'FAILED', 'SUCCEEDED')),
    job_public_id UUID NOT NULL,
    document_public_id UUID NOT NULL,
    attempt_public_id UUID NOT NULL,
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
    CONSTRAINT ux_contract_ocr_action_outbox_operation_key UNIQUE (operation_key)
);

CREATE INDEX ix_contract_ocr_action_outbox_ready
    ON contract_ocr_action_outbox (status, available_at, created_at)
    WHERE deleted_at IS NULL;

CREATE INDEX ix_contract_ocr_action_outbox_document
    ON contract_ocr_action_outbox (document_public_id, created_at DESC)
    WHERE deleted_at IS NULL;
