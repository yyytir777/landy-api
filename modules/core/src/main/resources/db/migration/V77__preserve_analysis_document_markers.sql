-- 업무 문서가 없는 보관 계약서도 분석 개인정보 정리 대상으로 판별한다.
-- 일반 업로드는 이 표식에 행을 만들지 않으며, 문서 삭제 후에도 회원 탈퇴 전까지 표식을 유지한다.
-- 백필과 트리거 교체 사이에 구 writer의 INSERT가 빠지지 않게 분석 쓰기를 같은 트랜잭션 동안 기다리게 한다.
LOCK TABLE contract_ocr_analyses IN SHARE ROW EXCLUSIVE MODE;

CREATE TABLE contract_analysis_documents (
    document_public_id UUID PRIMARY KEY,
    user_id BIGINT NOT NULL
);

CREATE INDEX ix_contract_analysis_documents_user ON contract_analysis_documents (user_id);

INSERT INTO contract_analysis_documents (document_public_id, user_id)
SELECT DISTINCT document_public_id, user_id FROM contract_ocr_analyses;

-- V76이 배포된 구 인스턴스도 같은 분석 INSERT 트리거를 통해 문서별 표식을 남긴다.
CREATE OR REPLACE FUNCTION contract_record_optional_analysis_usage() RETURNS TRIGGER
LANGUAGE plpgsql AS $$
BEGIN
    UPDATE contract_documents
    SET ocr_analysis_requested = TRUE
    WHERE document_public_id = NEW.document_public_id AND ocr_analysis_requested = FALSE;

    INSERT INTO contract_analysis_documents (document_public_id, user_id)
    VALUES (NEW.document_public_id, NEW.user_id)
    ON CONFLICT (document_public_id) DO NOTHING;

    INSERT INTO contract_analysis_owners (user_id, has_optional_analysis)
    VALUES (NEW.user_id, TRUE)
    ON CONFLICT (user_id) DO UPDATE SET has_optional_analysis = TRUE;
    RETURN NEW;
END;
$$;
