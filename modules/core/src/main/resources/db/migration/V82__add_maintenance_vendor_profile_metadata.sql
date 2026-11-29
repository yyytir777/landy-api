-- 수집 원본 값은 미확인과 0을 구분한다. 데이터 적재는 artifacts/maintenance-vendors/에서 수행한다.
-- Flyway가 꺼진 local의 선적용 후에도 동일한 스키마 파일을 사용할 수 있게 한다.
ALTER TABLE maintenance_vendors
    ADD COLUMN IF NOT EXISTS source_rating NUMERIC(2, 1),
    ADD COLUMN IF NOT EXISTS source_review_count INTEGER,
    ADD COLUMN IF NOT EXISTS source_regular_customer_count INTEGER,
    ADD COLUMN IF NOT EXISTS pricing_text TEXT,
    ADD COLUMN IF NOT EXISTS external_urls JSONB,
    ADD COLUMN IF NOT EXISTS business_hours_text TEXT;
