-- V28 1차 배포가 끝나 구버전 서버가 모두 내려간 뒤 적용하는 contract 단계다.
-- 클라이언트의 roomNumber API 필드는 유지하되, 서버 내부 원본은 rooms.name 하나로 정규화한다.

DROP TRIGGER IF EXISTS trg_rooms_sync_tenant_room_number ON rooms;
DROP FUNCTION IF EXISTS sync_tenant_room_number_from_room_name();

DROP TRIGGER IF EXISTS trg_tenants_sync_room_id_from_room_number ON tenants;
DROP FUNCTION IF EXISTS sync_tenant_room_id_from_room_number();

-- V15/V16의 room_number 기반 계약 중복 제약은 V28의 room_id 기반 제약으로 대체됐다.
ALTER TABLE tenants
    DROP CONSTRAINT IF EXISTS ex_tenants_property_room_contract_overlap;

-- 과거 일부 환경에 남아 있을 수 있는 V13 인덱스도 contract 단계에서 방어적으로 제거한다.
DROP INDEX IF EXISTS ux_tenants_property_room_active;

ALTER TABLE tenants
    DROP COLUMN room_number;
