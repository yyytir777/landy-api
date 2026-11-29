-- 기존 주차 계약은 롤링 배포와 데이터 호환을 위해 NULL을 허용하고,
-- 신규 계약의 필수 여부는 API 요청 검증에서 보장한다.
ALTER TABLE parking_contracts
    ADD COLUMN vehicle_number VARCHAR(32);
