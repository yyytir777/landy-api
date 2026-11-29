-- 계약서 검수 결과 푸시를 job당 1회만 보내기 위한 발송 마커.
-- 모든 document의 결정이 끝난 뒤 마지막 처리 경로가 이 컬럼을 선점(FOR UPDATE)하고 발송한다.
ALTER TABLE contract_ocr_jobs ADD COLUMN result_notified_at TIMESTAMP;
