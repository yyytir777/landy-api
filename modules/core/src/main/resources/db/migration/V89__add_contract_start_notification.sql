-- 기존·신규 계정 모두 명시적으로 켠 뒤에만 계약 시작 알림을 받는다.
ALTER TABLE users
    ADD COLUMN notify_contract_start BOOLEAN NOT NULL DEFAULT FALSE;

-- 기존 저장 값은 유지한다. 기존 행 검증은 다음 비트랜잭션 마이그레이션에서 별도 커밋으로 수행해
-- 칼럼·제약 변경의 배타 잠금을 전체 이력 스캔 동안 유지하지 않는다.
ALTER TABLE notifications DROP CONSTRAINT notifications_type_check;
ALTER TABLE notifications
    ADD CONSTRAINT notifications_type_check
        CHECK (type IN ('DUE', 'OVERDUE', 'CUSTOM', 'PAYMENT_RECORDED', 'CONTRACT_EXPIRING',
                        'CONTRACT_REGISTERED', 'CONTRACT_FAILED', 'CONTRACT_STARTING')) NOT VALID;
