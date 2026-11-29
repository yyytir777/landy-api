-- 계약서 수동 검수 결과 푸시 2종(등록 완료·인식 불가)을 알림 타입으로 허용한다.
ALTER TABLE notifications DROP CONSTRAINT IF EXISTS notifications_type_check;

ALTER TABLE notifications
    ADD CONSTRAINT notifications_type_check
        CHECK (type IN ('DUE', 'OVERDUE', 'CUSTOM', 'PAYMENT_RECORDED', 'CONTRACT_EXPIRING',
                        'CONTRACT_REGISTERED', 'CONTRACT_FAILED'));
