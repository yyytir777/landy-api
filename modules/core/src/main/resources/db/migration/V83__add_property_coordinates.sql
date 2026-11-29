-- 건물 주소의 비동기 geocoding 결과. 기존 건물은 다음 저장·수정 시 조회한다.
ALTER TABLE properties ADD COLUMN latitude DOUBLE PRECISION;
ALTER TABLE properties ADD COLUMN longitude DOUBLE PRECISION;
ALTER TABLE properties ADD CONSTRAINT chk_properties_coordinates CHECK (
    (latitude IS NULL AND longitude IS NULL)
    OR (latitude IS NOT NULL AND longitude IS NOT NULL
        AND latitude BETWEEN 32 AND 40 AND longitude BETWEEN 123 AND 133)
);
