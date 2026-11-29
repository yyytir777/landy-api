ALTER TABLE notifications
    ADD COLUMN parking_contract_id BIGINT;

CREATE INDEX ix_notifications_user_parking_contract_id
    ON notifications (user_id, parking_contract_id, notification_id DESC)
    WHERE deleted_at IS NULL AND parking_contract_id IS NOT NULL;
