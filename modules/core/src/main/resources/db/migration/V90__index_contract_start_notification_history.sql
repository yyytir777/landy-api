ALTER TABLE notifications VALIDATE CONSTRAINT notifications_type_check;

-- 삭제된 알림도 같은 계약 시작일의 생성 이력이다. 재실행·삭제 후에도 같은 키를 다시 만들지 않는다.
-- concurrent 생성 중단 뒤 repair·재실행에서도 같은 이름의 invalid index를 건너뛰지 않는다.
DROP INDEX CONCURRENTLY IF EXISTS ux_notifications_contract_starting_dedup;
CREATE UNIQUE INDEX CONCURRENTLY ux_notifications_contract_starting_dedup
    ON notifications (tenant_id, type, target_date)
    WHERE type = 'CONTRACT_STARTING';
