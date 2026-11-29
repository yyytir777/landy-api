-- 업로드·검수·보관은 OCR 실행과 별개다. 행·ID·sequence·index를 그대로 두고 업무 테이블 이름만 옮긴다.
-- 구 인스턴스는 아래의 갱신 가능한 view로 같은 행을 읽고 쓰며 같은 행 잠금을 사용한다.
ALTER TABLE contract_ocr_jobs RENAME TO contract_uploads;
ALTER TABLE contract_ocr_documents RENAME TO contract_documents;
ALTER TABLE contract_ocr_sources RENAME TO contract_sources;
ALTER TABLE contract_ocr_capacity_gate RENAME TO contract_capacity_gate;
ALTER TABLE contract_ocr_idempotency_receipts RENAME TO contract_idempotency_receipts;
ALTER TABLE contract_ocr_storage_outbox RENAME TO contract_storage_outbox;
ALTER TABLE contract_ocr_stored_documents RENAME TO contract_stored_documents;
ALTER TABLE contract_ocr_tenant_registration_receipts RENAME TO contract_tenant_registration_receipts;

-- 일반 검수에서 분석 테이블을 조회하지 않고 분석 개인정보 정리가 필요한 문서를 판별한다.
ALTER TABLE contract_documents
    ADD COLUMN ocr_analysis_requested BOOLEAN NOT NULL DEFAULT FALSE;

UPDATE contract_documents AS document
SET ocr_analysis_requested = TRUE
FROM (SELECT DISTINCT document_public_id FROM contract_ocr_analyses) AS analysis
WHERE document.document_public_id = analysis.document_public_id;

-- 문서가 없는 분석/attempt와 이미 삭제된 이력도 탈퇴 때 정리할 수 있도록 사용 여부만 보존한다.
-- 일반 업로드는 이 registry에 행을 만들지 않는다. 한번 사용한 표시는 삭제 후에도 지우지 않는다.
CREATE TABLE contract_analysis_owners (
    user_id BIGINT PRIMARY KEY,
    has_optional_analysis BOOLEAN NOT NULL DEFAULT FALSE,
    has_legacy_workflow BOOLEAN NOT NULL DEFAULT FALSE
);

INSERT INTO contract_analysis_owners (user_id, has_optional_analysis)
SELECT DISTINCT user_id, TRUE FROM contract_ocr_analyses;

INSERT INTO contract_analysis_owners (user_id, has_legacy_workflow)
SELECT user_id, TRUE
FROM (
    SELECT user_id FROM contract_ocr_attempts
    UNION
    SELECT document.user_id
    FROM contract_ocr_action_outbox AS action
    JOIN contract_documents AS document ON document.document_public_id = action.document_public_id
    UNION
    SELECT document.user_id
    FROM contract_ocr_outbox AS outbox
    JOIN contract_documents AS document ON document.document_public_id = outbox.document_public_id
) AS legacy_owner
ON CONFLICT (user_id) DO UPDATE SET has_legacy_workflow = TRUE;

-- 롤링 중 구 서버가 새 표시를 모르고 분석 행을 적재해도 같은 트랜잭션에서 사용 표시를 채운다.
-- 문서 version/감사 시각은 바꾸지 않아 새 서버의 동일 트랜잭션 JPA 쓰기와 충돌하지 않는다.
CREATE FUNCTION contract_record_optional_analysis_usage() RETURNS TRIGGER
LANGUAGE plpgsql AS $$
BEGIN
    UPDATE contract_documents
    SET ocr_analysis_requested = TRUE
    WHERE document_public_id = NEW.document_public_id AND ocr_analysis_requested = FALSE;

    INSERT INTO contract_analysis_owners (user_id, has_optional_analysis)
    VALUES (NEW.user_id, TRUE)
    ON CONFLICT (user_id) DO UPDATE SET has_optional_analysis = TRUE;
    RETURN NEW;
END;
$$;

CREATE TRIGGER contract_record_optional_analysis_usage
    AFTER INSERT ON contract_ocr_analyses
    FOR EACH ROW EXECUTE FUNCTION contract_record_optional_analysis_usage();

CREATE FUNCTION contract_record_legacy_attempt_usage() RETURNS TRIGGER
LANGUAGE plpgsql AS $$
BEGIN
    INSERT INTO contract_analysis_owners (user_id, has_legacy_workflow)
    VALUES (NEW.user_id, TRUE)
    ON CONFLICT (user_id) DO UPDATE SET has_legacy_workflow = TRUE;
    RETURN NEW;
END;
$$;

CREATE TRIGGER contract_record_legacy_attempt_usage
    AFTER INSERT ON contract_ocr_attempts
    FOR EACH ROW EXECUTE FUNCTION contract_record_legacy_attempt_usage();

CREATE FUNCTION contract_record_legacy_document_usage() RETURNS TRIGGER
LANGUAGE plpgsql AS $$
BEGIN
    INSERT INTO contract_analysis_owners (user_id, has_legacy_workflow)
    SELECT user_id, TRUE FROM contract_documents WHERE document_public_id = NEW.document_public_id
    ON CONFLICT (user_id) DO UPDATE SET has_legacy_workflow = TRUE;
    RETURN NEW;
END;
$$;

CREATE TRIGGER contract_record_legacy_action_usage
    AFTER INSERT ON contract_ocr_action_outbox
    FOR EACH ROW EXECUTE FUNCTION contract_record_legacy_document_usage();

CREATE TRIGGER contract_record_legacy_dispatch_usage
    AFTER INSERT ON contract_ocr_outbox
    FOR EACH ROW EXECUTE FUNCTION contract_record_legacy_document_usage();

-- 같은 물리 행을 가리키는 단순 view다. 구 column/sequence/index 이름도 롤링 호환을 위해 유지한다.
-- 모든 구 인스턴스·worker 종료를 확인하기 전에는 view와 구 컬럼을 제거하지 않는다.
CREATE VIEW contract_ocr_jobs AS SELECT * FROM contract_uploads;
CREATE VIEW contract_ocr_documents AS SELECT * FROM contract_documents;
CREATE VIEW contract_ocr_sources AS SELECT * FROM contract_sources;
CREATE VIEW contract_ocr_capacity_gate AS SELECT * FROM contract_capacity_gate;
CREATE VIEW contract_ocr_idempotency_receipts AS SELECT * FROM contract_idempotency_receipts;
CREATE VIEW contract_ocr_storage_outbox AS SELECT * FROM contract_storage_outbox;
CREATE VIEW contract_ocr_stored_documents AS SELECT * FROM contract_stored_documents;
CREATE VIEW contract_ocr_tenant_registration_receipts AS SELECT * FROM contract_tenant_registration_receipts;
