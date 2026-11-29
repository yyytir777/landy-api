-- 중단된 concurrent build의 invalid index도 Flyway repair 후 재실행에서 교체한다.
DROP INDEX CONCURRENTLY IF EXISTS idx_maintenance_vendors_location;

CREATE INDEX CONCURRENTLY idx_maintenance_vendors_location
    ON maintenance_vendors USING gist (location)
    WHERE deleted_at IS NULL AND location IS NOT NULL;
