-- 자동 납부 확인 푸시(PAYMENT_RECORDED)를 인앱 알림으로도 기록한다.
-- 즉시 발송 푸시라 outbox는 만들지 않지만, 알림 목록에서 확인할 수 있어야 한다.
ALTER TABLE notifications DROP CONSTRAINT IF EXISTS notifications_type_check;

ALTER TABLE notifications
    ADD CONSTRAINT notifications_type_check
        CHECK (type IN ('DUE', 'OVERDUE', 'CUSTOM', 'PAYMENT_RECORDED'));
