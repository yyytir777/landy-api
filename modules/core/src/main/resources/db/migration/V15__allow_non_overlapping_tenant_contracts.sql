-- 같은 건물·호실의 실제 계약 날짜가 겹칠 때만 중복으로 본다.
-- 종료일도 계약에 포함하므로 3월 15일 종료 후 새 계약은 3월 16일부터 가능하다.
CREATE EXTENSION IF NOT EXISTS btree_gist;

ALTER TABLE tenants
    ADD CONSTRAINT ex_tenants_property_room_contract_overlap
    EXCLUDE USING gist (
        property_id WITH =,
        room_number WITH =,
        daterange(start_date, end_date, '[]') WITH &&
    )
    WHERE (deleted_at IS NULL);

DROP INDEX IF EXISTS ux_tenants_property_room_active;
