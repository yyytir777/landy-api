-- outbox 발송을 claim(SENDING 선점) / send / mark 3단계로 분리하면서 SENDING 상태 추가.
-- 외부 I/O(FCM)를 트랜잭션 밖으로 빼고, 스케줄러·어드민 수동 dispatch 동시 실행 시 이중 발송을 방지한다.
ALTER TABLE notification_outbox
    DROP CONSTRAINT notification_outbox_status_check;

ALTER TABLE notification_outbox
    ADD CONSTRAINT notification_outbox_status_check
        CHECK (status IN ('PENDING', 'SENDING', 'SENT', 'FAILED', 'SKIPPED'));
