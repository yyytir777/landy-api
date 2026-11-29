package com.landy.core.maintenance.infra.persistence;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.SpringBootConfiguration;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.persistence.autoconfigure.EntityScan;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.jpa.repository.config.EnableJpaAuditing;
import org.springframework.data.jpa.repository.config.EnableJpaRepositories;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.junit.jupiter.Testcontainers;

import com.landy.core.fixture.MaintenanceEntityFixtures;
import com.landy.core.fixture.SharedPostgres;
import com.landy.core.maintenance.domain.entity.MaintenanceQuote;
import com.landy.core.maintenance.domain.entity.MaintenanceRequest;
import com.landy.core.maintenance.domain.type.MaintenanceCategory;
import com.landy.core.maintenance.domain.type.MaintenanceCloseReason;
import com.landy.core.maintenance.domain.type.MaintenanceQuoteStatus;
import com.landy.core.maintenance.domain.type.MaintenanceQuoteType;
import com.landy.core.maintenance.domain.type.MaintenanceTiming;
import com.landy.core.maintenance.domain.type.MaintenanceVendorStatus;
import com.landy.core.maintenance.domain.vo.MaintenanceDraftData;

/**
 * 공개 경로 저장소의 JSONB·소유자 조회와 운영 매핑 컬럼의 보존을 실제 PostgreSQL에서 검증한다. 운영 기록 왕복은 landy-admin,
 * 만료 후보 조회는 landy-batch가 검증한다.
 */
@Testcontainers(disabledWithoutDocker = true)
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@org.springframework.test.context.ActiveProfiles("test")
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.NONE,
        classes = MaintenanceRepositoryPostgresTest.TestApplication.class,
        properties = {
            "spring.config.import=classpath:landy-runtime.yml,classpath:landy-test.yml",
            "spring.flyway.enabled=true",
            "spring.jpa.hibernate.ddl-auto=validate"
        })
class MaintenanceRepositoryPostgresTest {

    static final SharedPostgres.Database POSTGRES = SharedPostgres.newDatabase();

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
        registry.add("spring.datasource.driver-class-name", () -> "org.postgresql.Driver");
    }

    @Autowired
    MaintenanceRequestRepository requests;

    @Autowired
    MaintenanceQuoteRepository quotes;

    @Autowired
    MaintenanceVendorRepository vendors;

    @Autowired
    PlatformTransactionManager transactionManager;

    @Autowired
    JdbcTemplate jdbc;

    @Test
    void unmappedImportedVendorMetadataSurvivesStatusChangeThroughThePublicMapping() {
        var collectedAt = LocalDateTime.of(2026, 9, 17, 14, 19, 16, 123456000);
        var introduction = "입주 청소 전문입니다.\n문의 050-0000-0000";
        Long vendorId = jdbc.queryForObject(
                """
                insert into maintenance_vendors(
                    name,phone,categories,source,source_id,source_url,source_collected_at,
                    introduction,source_category,created_at,updated_at)
                values('수집 업체','050-0000-0000','["CLEANING"]',?,?,?,?,?,?,now(),now())
                returning vendor_id
                """,
                Long.class,
                "DAANGN",
                "profile-1",
                "https://example.com/profiles/profile-1",
                collectedAt,
                introduction,
                "입주청소/이사청소");
        jdbc.update("""
                update maintenance_vendors
                set source_rating=4.7, source_review_count=11, source_regular_customer_count=34,
                    pricing_text='별도 문의', external_urls='["https://example.com/blog"]',
                    business_hours_text='08:00 - 22:00'
                where vendor_id=?
                """, vendorId);

        var tx = new TransactionTemplate(transactionManager);
        tx.executeWithoutResult(status -> {
            var vendor = vendors.findById(vendorId).orElseThrow();
            assertThat(vendor.getName()).isEqualTo("수집 업체");
            assertThat(vendor.getCategories()).containsExactly(MaintenanceCategory.CLEANING);
            ReflectionTestUtils.setField(vendor, "status", MaintenanceVendorStatus.INACTIVE);
        });

        assertThat(jdbc.queryForMap("""
                        select phone,source,source_id,source_url,source_collected_at,introduction,source_category,status,
                               source_rating,source_review_count,source_regular_customer_count,pricing_text,
                               external_urls->>0 as first_url,business_hours_text
                        from maintenance_vendors where vendor_id=?
                        """, vendorId))
                .containsEntry("phone", "050-0000-0000")
                .containsEntry("source", "DAANGN")
                .containsEntry("source_id", "profile-1")
                .containsEntry("source_url", "https://example.com/profiles/profile-1")
                .containsEntry("source_collected_at", java.sql.Timestamp.valueOf(collectedAt))
                .containsEntry("introduction", introduction)
                .containsEntry("source_category", "입주청소/이사청소")
                .containsEntry("source_rating", new java.math.BigDecimal("4.7"))
                .containsEntry("source_review_count", 11)
                .containsEntry("source_regular_customer_count", 34)
                .containsEntry("pricing_text", "별도 문의")
                .containsEntry("first_url", "https://example.com/blog")
                .containsEntry("business_hours_text", "08:00 - 22:00")
                .containsEntry("status", "INACTIVE");
    }

    @Test
    void persistsJsonFieldsAndReadsOperatorRecordedReplyThroughOwnedBatches() {
        var tx = new TransactionTemplate(transactionManager);
        var now = LocalDateTime.of(2026, 9, 17, 14, 0);
        Long requestId = tx.execute(status -> {
            var vendor = vendors.save(MaintenanceEntityFixtures.activeVendor(
                    "업체", "서울", 37.0, 127.0, List.of(MaintenanceCategory.CLEANING), "서울"));
            var request = requests.save(MaintenanceRequest.createDraft(
                    100L,
                    new MaintenanceDraftData(
                            null,
                            "서울시",
                            37.0,
                            127.0,
                            "2층",
                            MaintenanceCategory.CLEANING,
                            "이사 전 전체 청소 요청합니다",
                            MaintenanceTiming.ASAP,
                            List.of(vendor.getVendorId()))));
            var quote = quotes.save(
                    MaintenanceQuote.createPending(request.getRequestId(), vendor.getVendorId(), vendor.getName()));
            request.submit(now);
            assertThat(quote.getAvailableDates()).isEmpty();
            return request.getRequestId();
        });
        // 운영자 전달·회신 기록 뒤의 행이다. 공개 매핑은 이 컬럼을 쓰지 않고 읽기만 한다.
        jdbc.update(
                "update maintenance_requests set status='COLLECTING', collection_started_at=?, closes_at=? where request_id=?",
                now,
                now.plusHours(48),
                requestId);
        jdbc.update(
                "update maintenance_quotes set status='RECEIVED', sent_at=?, responded_at=?, recorded_at=?,"
                        + " quote_type='RANGE', min_amount=100, max_amount=200, travel_fee_included=true,"
                        + " materials_fee_included=true, available_dates=CAST(? AS jsonb), conditions='조건',"
                        + " operator_note='통화', processing_status=null where request_id=?",
                now,
                now.plusHours(1),
                now.plusHours(2),
                "[\"2026-09-20\"]",
                requestId);
        tx.executeWithoutResult(status -> {
            var locked = requests.findActiveByRequestIdForUpdate(requestId).orElseThrow();
            assertThat(locked.getDraftVendorIds()).isEmpty();
            assertThat(requests.findByUserIdAndDeletedAtIsNullOrderByCreatedAtDescRequestIdDesc(
                                    100L, PageRequest.of(0, 1))
                            .getContent())
                    .hasSize(1);
            assertThat(requests.findByUserIdAndDeletedAtIsNullOrderByCreatedAtDescRequestIdDesc(
                                    200L, PageRequest.of(0, 1))
                            .getContent())
                    .isEmpty();
            assertThat(locked.getCollectionStartedAt()).isEqualTo(now);
            assertThat(locked.getClosesAt()).isEqualTo(now.plusHours(48));
            var quote = quotes.findByRequestIdInAndDeletedAtIsNullOrderByQuoteIdAsc(List.of(requestId))
                    .getFirst();
            assertThat(quote.getStatus()).isEqualTo(MaintenanceQuoteStatus.RECEIVED);
            assertThat(quote.getQuoteType()).isEqualTo(MaintenanceQuoteType.RANGE);
            assertThat(quote.getAvailableDates()).containsExactly(LocalDate.of(2026, 9, 20));
            assertThat(quote.getMinAmount()).isEqualTo(100L);
            assertThat(quote.getRecordedAt()).isEqualTo(now.plusHours(2));
            assertThat(vendors.findByVendorIdInAndStatusAndDeletedAtIsNull(
                                    List.of(quote.getVendorId()), MaintenanceVendorStatus.ACTIVE)
                            .getFirst()
                            .getCategories())
                    .containsExactly(MaintenanceCategory.CLEANING);
        });
    }

    @Test
    void userClosureUpdatesOnlyItsColumnsAndKeepsOperatorRecords() {
        var tx = new TransactionTemplate(transactionManager);
        var now = LocalDateTime.of(2026, 9, 18, 14, 0);
        Long requestId = tx.execute(status -> {
            var vendor = vendors.save(
                    MaintenanceEntityFixtures.activeVendor("마감 업체", List.of(MaintenanceCategory.CLEANING)));
            var request = requests.save(MaintenanceRequest.createDraft(
                    901L,
                    new MaintenanceDraftData(
                            null,
                            "서울시",
                            null,
                            null,
                            null,
                            MaintenanceCategory.CLEANING,
                            "이사 전 전체 청소 요청합니다",
                            MaintenanceTiming.ASAP,
                            List.of(vendor.getVendorId()))));
            request.submit(now);
            quotes.save(MaintenanceQuote.createPending(request.getRequestId(), vendor.getVendorId(), vendor.getName()));
            return request.getRequestId();
        });
        jdbc.update(
                "update maintenance_requests set status='COLLECTING', collection_started_at=?, closes_at=?,"
                        + " processing_status='DELAYED', processing_closes_at=?, processing_updated_by_user_id=70"
                        + " where request_id=?",
                now,
                now.plusDays(3),
                now.plusDays(3),
                requestId);
        jdbc.update(
                "update maintenance_quotes set status='WAITING', sent_at=?, sent_by_user_id=71, delivery_channel='PHONE',"
                        + " processing_status='DELAYED', processing_updated_by_user_id=72 where request_id=?",
                now,
                requestId);

        tx.executeWithoutResult(status -> {
            var request = requests.findActiveByRequestIdForUpdate(requestId).orElseThrow();
            request.close(MaintenanceCloseReason.MANUAL, now.plusHours(1));
            quotes.findByRequestIdAndDeletedAtIsNullOrderByQuoteIdAsc(requestId)
                    .forEach(quote -> quote.closeUnanswered(request.getCloseReason()));
        });

        assertThat(jdbc.queryForMap(
                        "select status,closes_at,processing_status,processing_closes_at,processing_updated_by_user_id"
                                + " from maintenance_requests where request_id=?",
                        requestId))
                .containsEntry("status", "CLOSED")
                .containsEntry("closes_at", java.sql.Timestamp.valueOf(now.plusDays(3)))
                .containsEntry("processing_status", null)
                .containsEntry("processing_closes_at", java.sql.Timestamp.valueOf(now.plusDays(3)))
                .containsEntry("processing_updated_by_user_id", 70L);
        assertThat(jdbc.queryForMap(
                        "select status,sent_at,sent_by_user_id,delivery_channel,processing_status"
                                + " from maintenance_quotes where request_id=?",
                        requestId))
                .containsEntry("status", "CLOSED")
                .containsEntry("sent_at", java.sql.Timestamp.valueOf(now))
                .containsEntry("sent_by_user_id", 71L)
                .containsEntry("delivery_channel", "PHONE")
                .containsEntry("processing_status", null);
    }

    @SpringBootConfiguration
    @EnableAutoConfiguration
    @EnableJpaAuditing
    @EntityScan(basePackageClasses = MaintenanceRequest.class)
    @EnableJpaRepositories(basePackageClasses = MaintenanceRequestRepository.class)
    static class TestApplication {}
}
