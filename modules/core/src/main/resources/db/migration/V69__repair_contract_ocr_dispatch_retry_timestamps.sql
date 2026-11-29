-- 이전 dispatcher는 Asia/Seoul 벽시계를 UTC로 해석해 시도 시각을 9시간 미래에 기록했다.
-- 구버전 OCR listener/scheduler를 중지·drain한 뒤 적용한다. 새 dispatcher는 UTC로 기록한다.
-- 미래의 마지막 시도 때문에 새 코드에서 회수할 수 없는 활성 FAILED/SENDING만 보정한다.
-- 정상 UTC 값, 완료 이력, 감사 시각(KST), 사람이 검수 중인 attempt deadline은 유지한다.
WITH repaired AS (
    UPDATE contract_ocr_outbox
    SET last_attempted_at = last_attempted_at - INTERVAL '9 hours',
        available_at = CASE
            WHEN available_at > (CURRENT_TIMESTAMP AT TIME ZONE 'UTC')
                THEN available_at - INTERVAL '9 hours'
            ELSE available_at
        END
    WHERE deleted_at IS NULL
      AND status IN ('FAILED', 'SENDING')
      AND last_attempted_at > (CURRENT_TIMESTAMP AT TIME ZONE 'UTC')
    RETURNING document_public_id, attempt_public_id
)
UPDATE contract_ocr_documents AS document
SET retry_available_at = document.retry_available_at - INTERVAL '9 hours'
FROM repaired
WHERE document.document_public_id = repaired.document_public_id
  AND document.current_attempt_public_id = repaired.attempt_public_id
  AND document.deleted_at IS NULL
  AND document.error_type = 'DISPATCH_FAILED'
  AND document.retry_available_at > (CURRENT_TIMESTAMP AT TIME ZONE 'UTC');
