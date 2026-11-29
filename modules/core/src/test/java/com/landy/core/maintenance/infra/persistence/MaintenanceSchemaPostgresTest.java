package com.landy.core.maintenance.infra.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import java.util.Map;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.junit.jupiter.Testcontainers;

import com.landy.core.fixture.PostgresFlywayTestFixture;
import com.landy.core.fixture.SharedPostgres;

@Testcontainers(disabledWithoutDocker = true)
class MaintenanceSchemaPostgresTest {

    static final SharedPostgres.Database POSTGRES = SharedPostgres.newDatabase();

    static JdbcTemplate jdbc;

    @BeforeAll
    static void migrate() {
        jdbc = new JdbcTemplate(
                new DriverManagerDataSource(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword()));
        migrateThrough("81");
        List<Map<String, Object>> existingHistory = jdbc.queryForList(
                "SELECT version, script, checksum, success FROM flyway_schema_history ORDER BY installed_rank");
        Long vendorId = jdbc.queryForObject("""
                INSERT INTO maintenance_vendors(name, phone, categories, created_at, updated_at)
                VALUES ('기존 업체', '010-0000-0000', '["CLEANING"]'::jsonb, now(), now())
                RETURNING vendor_id
                """, Long.class);
        Long propertyId = jdbc.queryForObject("""
                INSERT INTO properties(user_id, name, address, created_at, updated_at)
                VALUES (900001, '기존 건물', '서울 기존 주소', now(), now()) RETURNING property_id
                """, Long.class);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM pg_extension WHERE extname='postgis'", Long.class))
                .isZero();

        migrateThrough("82");
        assertThat(jdbc.queryForObject("""
                SELECT source_rating IS NULL AND source_review_count IS NULL
                    AND source_regular_customer_count IS NULL AND pricing_text IS NULL
                    AND external_urls IS NULL AND business_hours_text IS NULL
                FROM maintenance_vendors WHERE vendor_id = ?
                """, Boolean.class, vendorId)).isTrue();
        jdbc.update(
                "UPDATE maintenance_vendors SET source_rating = 4.5, source_review_count = 12 WHERE vendor_id = ?",
                vendorId);

        migrateThrough("83");
        assertThat(jdbc.queryForObject(
                        "SELECT latitude IS NULL AND longitude IS NULL FROM properties WHERE property_id = ?",
                        Boolean.class,
                        propertyId))
                .isTrue();
        jdbc.update("UPDATE properties SET latitude = 37.5, longitude = 127.0 WHERE property_id = ?", propertyId);

        migrateThrough("84");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM pg_extension WHERE extname='postgis'", Long.class))
                .isEqualTo(1L);
        assertThat(jdbc.queryForObject("""
                SELECT ST_AsText(ST_SnapToGrid(ST_Transform(ST_Point(127.0,37.5,4326),3857),1000.0))
                """, String.class)).startsWith("POINT(");
        migrateThrough("85");
        jdbc.update("UPDATE maintenance_vendors SET latitude = 37.5, longitude = 127.0 WHERE vendor_id = ?", vendorId);
        migrateThrough("88");
        assertThat(jdbc.queryForMap(
                        "SELECT ST_SRID(location) AS srid, ST_X(location) AS longitude, ST_Y(location) AS latitude FROM maintenance_vendors WHERE vendor_id = ?",
                        vendorId))
                .containsEntry("srid", 4326)
                .containsEntry("longitude", 127.0)
                .containsEntry("latitude", 37.5);
        assertThat(jdbc.queryForMap("""
                        SELECT i.indisvalid, am.amname, pg_get_expr(i.indpred, i.indrelid) AS predicate
                        FROM pg_index i JOIN pg_class c ON c.oid = i.indexrelid
                        JOIN pg_am am ON am.oid = c.relam
                        WHERE c.relname = 'idx_maintenance_vendors_location'
                        """))
                .containsEntry("indisvalid", true)
                .containsEntry("amname", "gist")
                .containsEntry("predicate", "((deleted_at IS NULL) AND (location IS NOT NULL))");
        assertThat(jdbc.queryForObject("""
                SELECT count(*) FROM information_schema.tables
                WHERE table_schema='public' AND table_name='admin_google_ads_credentials'
                """, Long.class)).isEqualTo(1L);
        assertThat(jdbc.queryForObject(
                        "SELECT name = '기존 업체' AND source_rating = 4.5 AND source_review_count = 12 FROM maintenance_vendors WHERE vendor_id = ?",
                        Boolean.class,
                        vendorId))
                .isTrue();
        assertThat(jdbc.queryForObject(
                        "SELECT name = '기존 건물' AND address = '서울 기존 주소' AND latitude = 37.5 AND longitude = 127.0 FROM properties WHERE property_id = ?",
                        Boolean.class,
                        propertyId))
                .isTrue();
        assertThat(
                        jdbc.queryForList(
                                "SELECT version, script, checksum, success FROM flyway_schema_history WHERE version::integer <= 81 ORDER BY installed_rank"))
                .isEqualTo(existingHistory);
        jdbc.update("DELETE FROM maintenance_vendors WHERE vendor_id = ?", vendorId);
        jdbc.update("DELETE FROM properties WHERE property_id = ?", propertyId);

        Long requestId = jdbc.queryForObject("""
                INSERT INTO maintenance_requests (user_id, title, area_name, description, address_snapshot, created_at, updated_at)
                VALUES (900001, '배관 수리', '역삼동', '싱크대 배관 교체 요청입니다', '서울 기존 주소', now(), now())
                RETURNING request_id
                """, Long.class);
        migrateThrough("99");
        assertThat(jdbc.queryForObject("""
                SELECT count(*) FROM information_schema.columns
                WHERE table_schema = current_schema() AND table_name = 'maintenance_requests'
                  AND column_name IN ('title', 'area_name')
                """, Long.class)).isZero();
        assertThat(jdbc.queryForMap(
                        "SELECT description, address_snapshot FROM maintenance_requests WHERE request_id = ?",
                        requestId))
                .containsEntry("description", "싱크대 배관 교체 요청입니다")
                .containsEntry("address_snapshot", "서울 기존 주소");
    }

    /** 기존 이력을 그대로 검증하며 같은 DB에서 다음 기능의 마이그레이션을 적용한다. */
    private static void migrateThrough(String version) {
        Flyway flyway = PostgresFlywayTestFixture.configure()
                .dataSource(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword())
                .locations("classpath:db/migration")
                .target(version)
                .load();
        flyway.migrate();
        flyway.validate();
    }

    @BeforeEach
    void clear() {
        jdbc.execute("""
                TRUNCATE maintenance_quote_corrections, maintenance_request_photos,
                         maintenance_quotes, maintenance_requests, maintenance_vendors RESTART IDENTITY
                """);
    }

    @Test
    void locationTracksSqlCoordinatesAndNulls() {
        vendor(null, null);
        jdbc.update("UPDATE maintenance_vendors SET latitude = 37.5, longitude = 127.0");
        assertThat(jdbc.queryForObject("SELECT ST_AsEWKT(location) FROM maintenance_vendors", String.class))
                .isEqualTo("SRID=4326;POINT(127 37.5)");
        jdbc.update("UPDATE maintenance_vendors SET latitude = 38.0, longitude = 128.0");
        assertThat(jdbc.queryForObject("SELECT ST_AsEWKT(location) FROM maintenance_vendors", String.class))
                .isEqualTo("SRID=4326;POINT(128 38)");

        for (Double[] coordinates : new Double[][] {
            {null, 127.0},
            {37.5, null},
            {91.0, 127.0},
            {37.5, 181.0},
            {Double.NaN, 127.0},
            {37.5, Double.NaN},
            {Double.POSITIVE_INFINITY, 127.0},
            {37.5, Double.NEGATIVE_INFINITY}
        }) {
            jdbc.update("UPDATE maintenance_vendors SET latitude = ?, longitude = ?", coordinates[0], coordinates[1]);
            assertThat(jdbc.queryForObject("SELECT location IS NULL FROM maintenance_vendors", Boolean.class))
                    .isTrue();
        }
        jdbc.update("UPDATE maintenance_vendors SET latitude = -90.0, longitude = -180.0");
        assertThat(jdbc.queryForObject("SELECT ST_AsEWKT(location) FROM maintenance_vendors", String.class))
                .isEqualTo("SRID=4326;POINT(-180 -90)");
    }

    @Test
    void pendingAmountIsNullAndDuplicateVendorIsRejected() {
        pending();
        assertThat(jdbc.queryForObject("select min_amount from maintenance_quotes", Long.class))
                .isNull();
        assertThatThrownBy(this::pending).isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void correctionRevisionIsUniqueWithinEachQuote() {
        correction(1L, 1);

        assertThatThrownBy(() -> correction(1L, 1)).isInstanceOf(DataIntegrityViolationException.class);
        correction(1L, 2);
        correction(2L, 1);

        assertThat(jdbc.queryForObject("select count(*) from maintenance_quote_corrections", Long.class))
                .isEqualTo(3L);
    }

    @Test
    void photoStorageKeyCannotBeSharedByDifferentRequests() {
        photo(1L, "maintenance/photos/photo-1");

        assertThatThrownBy(() -> photo(2L, "maintenance/photos/photo-1"))
                .isInstanceOf(DataIntegrityViolationException.class);
        photo(2L, "maintenance/photos/photo-2");

        assertThat(jdbc.queryForObject("select count(*) from maintenance_request_photos", Long.class))
                .isEqualTo(2L);
    }

    @Test
    void photoRequiresRequestIdAndStorageKey() {
        assertThatThrownBy(() -> photo(null, "maintenance/photos/photo-1"))
                .isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> photo(1L, null)).isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void manualVendorsMayOmitAllSourceMetadataWithoutColliding() {
        vendor(null, null);
        vendor(null, null);

        assertThat(jdbc.queryForObject("""
                        select count(*) from maintenance_vendors
                        where source is null and source_id is null and source_url is null
                          and source_collected_at is null and introduction is null and source_category is null
                          and map_category is null
                        """, Long.class)).isEqualTo(2L);
    }

    @Test
    void collectedVendorMayOmitPhone() {
        jdbc.update("""
                insert into maintenance_vendors(name,phone,categories,status,source,source_id,created_at,updated_at)
                values('연락처 미수집 업체',null,'["CLEANING"]','ACTIVE','daangn','without-phone',now(),now())
                """);

        assertThat(jdbc.queryForObject(
                        "select count(*) from maintenance_vendors where source_id='without-phone' and phone is null",
                        Long.class))
                .isEqualTo(1L);
    }

    @Test
    void vendorProfileMetadataIsOptionalAndStoresSourceValues() {
        vendor("daangn", "with-profile");
        vendor(null, null);
        jdbc.update("""
                update maintenance_vendors
                set source_rating=4.7, source_review_count=11, source_regular_customer_count=34,
                    pricing_text='별도 문의', external_urls='["https://example.com/blog","https://example.com/site"]',
                    business_hours_text='08:00 - 22:00'
                where source_id='with-profile'
                """);

        assertThat(jdbc.queryForMap("""
                        select source_rating::text as rating, source_review_count, source_regular_customer_count,
                               pricing_text, jsonb_array_length(external_urls) as link_count, business_hours_text
                        from maintenance_vendors where source_id='with-profile'
                        """))
                .containsEntry("rating", "4.7")
                .containsEntry("source_review_count", 11)
                .containsEntry("source_regular_customer_count", 34)
                .containsEntry("pricing_text", "별도 문의")
                .containsEntry("link_count", 2)
                .containsEntry("business_hours_text", "08:00 - 22:00");
        assertThat(jdbc.queryForObject("""
                        select count(*) from maintenance_vendors where source is null
                          and source_rating is null and source_review_count is null
                          and source_regular_customer_count is null and pricing_text is null
                          and external_urls is null and business_hours_text is null
                        """, Long.class)).isEqualTo(1L);
    }

    @Test
    void duplicateSourceIdentityIsRejectedForActiveVendors() {
        vendor("DAANGN", "profile-1");

        assertThatThrownBy(() -> vendor("DAANGN", "profile-1")).isInstanceOf(DataIntegrityViolationException.class);
        assertThat(jdbc.queryForObject("select count(*) from maintenance_vendors", Long.class))
                .isEqualTo(1L);
    }

    @Test
    void deletedVendorStillReservesItsSourceIdentity() {
        vendor("DAANGN", "profile-1");
        jdbc.update("update maintenance_vendors set deleted_at=now(),status='INACTIVE'");

        assertThatThrownBy(() -> vendor("DAANGN", "profile-1")).isInstanceOf(DataIntegrityViolationException.class);
        assertThat(jdbc.queryForObject(
                        "select count(*) from maintenance_vendors where deleted_at is not null", Long.class))
                .isEqualTo(1L);
    }

    @Test
    void sourceIdentityIsNamespacedBySource() {
        vendor("DAANGN", "profile-1");
        vendor("OTHER_SOURCE", "profile-1");
        vendor("DAANGN", "profile-2");

        assertThat(jdbc.queryForObject("select count(distinct vendor_id) from maintenance_vendors", Long.class))
                .isEqualTo(3L);
    }

    private void vendor(String source, String sourceId) {
        jdbc.update("""
                insert into maintenance_vendors(name,phone,categories,status,source,source_id,created_at,updated_at)
                values('업체','010','["CLEANING"]','ACTIVE',?,?,now(),now())
                """, source, sourceId);
    }

    private void pending() {
        jdbc.update(
                "insert into maintenance_quotes(request_id,vendor_id,vendor_name_snapshot,status,created_at,updated_at) values(1,1,'업체','PENDING_DISPATCH',now(),now())");
    }

    private void correction(Long quoteId, int revision) {
        jdbc.update("""
                insert into maintenance_quote_corrections(
                    request_id,quote_id,revision,reason,before_response,after_response,
                    corrected_at,corrected_by_user_id,created_at,updated_at)
                values(1,?,?,'금액 정정',
                    '{"status":"RECEIVED","respondedAt":"2026-09-19T12:00:00","availableDates":[],"minAmount":10}',
                    '{"status":"RECEIVED","respondedAt":"2026-09-19T12:00:00","availableDates":[],"minAmount":20}',
                    now(),1,now(),now())
                """, quoteId, revision);
    }

    private void photo(Long requestId, String storageKey) {
        jdbc.update("""
                insert into maintenance_request_photos(
                    request_id,user_id,storage_key,content_type,size_bytes,status,created_at,updated_at)
                values(?,1,?,'image/jpeg',100,'UPLOADING',now(),now())
                """, requestId, storageKey);
    }
}
