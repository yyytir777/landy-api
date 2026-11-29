-- 계약 종료 3개월 전 알림의 사용자 상위 토글을 추가한다.
ALTER TABLE users
    ADD COLUMN IF NOT EXISTS notify_contract_expiry BOOLEAN NOT NULL DEFAULT TRUE;

ALTER TABLE notifications DROP CONSTRAINT IF EXISTS notifications_type_check;

ALTER TABLE notifications
    ADD CONSTRAINT notifications_type_check
        CHECK (type IN ('DUE', 'OVERDUE', 'CUSTOM', 'PAYMENT_RECORDED', 'CONTRACT_EXPIRING'));

-- 같은 임차인의 같은 계약 종료일에는 계약 만료 알림을 한 번만 생성한다.
CREATE UNIQUE INDEX ux_notifications_contract_expiring_dedup
    ON notifications (tenant_id, type, target_date)
    WHERE deleted_at IS NULL AND type = 'CONTRACT_EXPIRING';
