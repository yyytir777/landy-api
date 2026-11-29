-- 처리 입력의 기한을 공통 모집 기한과 분리해 기한 재연장 및 동일 재시도를 구분한다.
-- 기존 행의 마지막 입력은 현재 공통 기한에서 복원할 수 없으므로 임의로 역산하지 않는다.
-- 기존 DELAYED 행은 다음 유효한 처리 변경에서 입력 기한을 기록한다.
ALTER TABLE maintenance_requests ADD COLUMN processing_closes_at TIMESTAMP;
ALTER TABLE maintenance_quotes ADD COLUMN processing_closes_at TIMESTAMP;

-- 지도 마커용 업체 메타데이터. 운영자가 일괄 적재하는 값이라 등록 API에서는 받지 않는다.
-- source_location_label은 업체 소재 동네이며, 서비스 제공 가능 지역인 service_area_description과 구분한다.
ALTER TABLE maintenance_vendors
    ADD COLUMN source_location_label VARCHAR(100),
    ADD COLUMN map_category VARCHAR(32);

-- 뷰포트(bbox) 조회 전용 partial 인덱스. 술어를 조회 조건과 일치시켜야 타므로
-- 지도 쿼리는 status='ACTIVE' AND deleted_at IS NULL을 그대로 사용한다.
-- 한국 지도 뷰포트는 세로가 짧아 위도 선택도가 높으므로 위도를 선행 컬럼으로 둔다.
CREATE INDEX idx_maintenance_vendors_coordinates
    ON maintenance_vendors (latitude, longitude)
    WHERE deleted_at IS NULL AND status = 'ACTIVE' AND latitude IS NOT NULL;
