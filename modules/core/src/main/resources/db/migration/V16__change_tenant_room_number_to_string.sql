ALTER TABLE tenants
    DROP CONSTRAINT ex_tenants_property_room_contract_overlap;

ALTER TABLE tenants
    ALTER COLUMN room_number TYPE VARCHAR(255) USING room_number::VARCHAR(255);

ALTER TABLE tenants
    ADD CONSTRAINT ex_tenants_property_room_contract_overlap
    EXCLUDE USING gist (
        property_id WITH =,
        room_number WITH =,
        daterange(start_date, end_date, '[]') WITH &&
    )
    WHERE (deleted_at IS NULL);
