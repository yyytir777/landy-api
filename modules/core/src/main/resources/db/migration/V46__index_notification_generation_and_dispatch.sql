-- Batch 전체 멱등 재생은 DUE/CONTRACT_EXPIRING의 soft delete된 생성 이력까지 조회한다.
-- 사용자별 조회가 notifications 전체 스캔으로 커지지 않도록 deleted_at 조건 없는 보조 인덱스를 둔다.
-- concurrent build 중단은 같은 이름의 invalid index를 남길 수 있다. Flyway repair 후 재실행이
-- invalid index를 건너뛰지 않도록 먼저 제거한 뒤 다시 생성한다.
DROP INDEX CONCURRENTLY IF EXISTS ix_notifications_scheduled_generation_history;

CREATE INDEX CONCURRENTLY ix_notifications_scheduled_generation_history
    ON notifications (tenant_id, type, target_date);

-- 1분 주기 dispatcher가 누적된 SENT/SKIPPED 이력 전체를 매번 스캔·정렬하지 않도록
-- 발송 가능한 행만 created_at 순으로 담는다. 정렬 키를 선두에 두어야 LIMIT에서 조기 종료된다.
-- 상태 조건은 findAllReadyToDispatch의 리터럴 목록과 같아야 부분 인덱스가 선택된다.
DROP INDEX CONCURRENTLY IF EXISTS ix_notification_outbox_dispatch_ready;

CREATE INDEX CONCURRENTLY ix_notification_outbox_dispatch_ready
    ON notification_outbox (created_at, notification_outbox_event_id)
    WHERE deleted_at IS NULL
      AND status IN ('PENDING', 'SENDING', 'FAILED');
