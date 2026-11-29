-- 한 건물 안에서 활성 임차인의 호실 번호는 유일하다.
-- soft delete된 임차인은 제외해 같은 호실 번호를 다시 사용할 수 있게 한다.
CREATE UNIQUE INDEX IF NOT EXISTS ux_tenants_property_room_active
    ON tenants (property_id, room_number)
    WHERE deleted_at IS NULL;
