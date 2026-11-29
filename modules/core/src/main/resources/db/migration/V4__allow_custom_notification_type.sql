-- 어드민 수동 발송 알림 타입(CUSTOM) 허용
-- V1의 notifications_type_check 는 ('DUE', 'OVERDUE')만 허용해 CUSTOM insert가 막힌다.
ALTER TABLE notifications DROP CONSTRAINT IF EXISTS notifications_type_check;

ALTER TABLE notifications
    ADD CONSTRAINT notifications_type_check
        CHECK (type IN ('DUE', 'OVERDUE', 'CUSTOM'));
