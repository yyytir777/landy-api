-- 2차 배포(contract): V57과 새 Tenant 서버로 모든 인스턴스·배치가 교체된 뒤에만 배포한다.
-- 1차 배포 산출물에는 이 파일을 포함하지 않는다. Flyway target 설정으로 단계를 대신하지 않는다.
-- 1차 서버는 삭제 대상에 읽기·쓰기 의존이 없으므로 2차 서버와 롤링 공존할 수 있다.
-- V57 이후 예상 밖 쓰기가 있었는지 잠금 아래 다시 검사하고, 정리 전체를 한 트랜잭션으로 적용한다.
-- 탈퇴 처리의 건물 → 알림 접근 순서와 맞춘다.
LOCK TABLE properties, parking_contracts, parking_customers, parking_billing_policies, parking_payments, notifications
    IN ACCESS EXCLUSIVE MODE;

DO $$
BEGIN
    IF EXISTS (SELECT 1 FROM parking_contracts)
       OR EXISTS (SELECT 1 FROM parking_customers)
       OR EXISTS (SELECT 1 FROM parking_billing_policies)
       OR EXISTS (SELECT 1 FROM parking_payments)
       OR EXISTS (SELECT 1 FROM notifications WHERE parking_contract_id IS NOT NULL)
       OR EXISTS (SELECT 1 FROM properties WHERE property_type = 'PARKING_LOT')
    THEN
        RAISE EXCEPTION 'separate parking data or parking-lot properties exist: reconcile before removing legacy schema';
    END IF;
END;
$$;

DROP TABLE parking_payments;
DROP TABLE parking_billing_policies;
DROP TABLE parking_contracts;
DROP TABLE parking_customers;

-- 건물 ID·이름·주소·계약 연결을 보존하고, 새 서버가 사용하지 않는 분류만 제거한다.
DROP INDEX ix_properties_user_type_name_active;
ALTER TABLE properties DROP COLUMN property_type;

CREATE INDEX ix_properties_user_name_active
    ON properties (user_id, name)
    WHERE deleted_at IS NULL;
