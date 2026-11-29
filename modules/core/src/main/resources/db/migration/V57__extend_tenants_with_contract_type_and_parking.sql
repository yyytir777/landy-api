-- 1차 배포(expand): 구 서버가 사용하는 테이블·컬럼·기본값은 그대로 둔다.
-- 이 마이그레이션과 옛 주차/PropertyType DB 의존을 제거한 서버를 먼저 배포한다.
-- 모든 구 서버의 요청·배치가 종료되기 전에는 새 계약 유형/주차 정보 쓰기를 활성화하지 않는다.
-- 예상 밖 기존 데이터는 전환에서 누락하지 않고, 스키마 변경 전에 배포를 중단한다.
DO $$
BEGIN
    IF EXISTS (SELECT 1 FROM parking_contracts)
       OR EXISTS (SELECT 1 FROM parking_customers)
       OR EXISTS (SELECT 1 FROM parking_billing_policies)
       OR EXISTS (SELECT 1 FROM parking_payments)
       OR EXISTS (SELECT 1 FROM notifications WHERE parking_contract_id IS NOT NULL)
       OR EXISTS (SELECT 1 FROM properties WHERE property_type = 'PARKING_LOT')
    THEN
        RAISE EXCEPTION 'separate parking data or parking-lot properties exist: reconcile before Tenant v1 rollout';
    END IF;
END;
$$;

ALTER TABLE tenants
    ADD COLUMN contract_type VARCHAR(32) NOT NULL DEFAULT 'ROOM',
    ADD COLUMN parking_enabled BOOLEAN NOT NULL DEFAULT FALSE,
    ADD COLUMN vehicle_number VARCHAR(32);

ALTER TABLE tenants
    ADD CONSTRAINT tenants_contract_type_check
        CHECK (contract_type IN ('ROOM', 'COMMERCIAL', 'PARKING', 'OTHERS')),
    ADD CONSTRAINT tenants_parking_enabled_check
        CHECK (contract_type <> 'PARKING' OR parking_enabled),
    ADD CONSTRAINT tenants_vehicle_number_check
        CHECK (vehicle_number IS NULL OR (parking_enabled AND vehicle_number ~ '[^[:space:]]'));

-- 무기명 Room은 월주차 Tenant마다 하나씩 만든다. 이름 유일 인덱스는 NULL을 서로 구분하므로 유지한다.
ALTER TABLE rooms ALTER COLUMN name DROP NOT NULL;

-- properties.property_type NOT NULL DEFAULT 'BUILDING'은 유지한다.
-- 새 서버의 Property INSERT가 이 컬럼을 생략해도 구 서버가 계속 읽을 수 있다.
-- parking_* 4개 테이블과 property_type의 물리 삭제는 별도 배포의 V58에서만 수행한다.
