package com.landy.admin.implementation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.SpringBootConfiguration;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.persistence.autoconfigure.EntityScan;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.ComponentScan;
import org.springframework.context.annotation.FilterType;
import org.springframework.context.annotation.Import;
import org.springframework.data.jpa.repository.config.EnableJpaRepositories;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.junit.jupiter.Testcontainers;

import com.landy.admin.application.AdminMaintenanceQueryService;
import com.landy.admin.application.dto.AdminMaintenanceDetail;
import com.landy.admin.application.dto.AdminMaintenanceListResponse;
import com.landy.admin.domain.entity.AdminMaintenanceRequestOperation;
import com.landy.admin.domain.type.AdminMaintenanceQuoteStatus;
import com.landy.admin.domain.type.AdminMaintenanceQuoteType;
import com.landy.admin.domain.type.AdminMaintenanceRequestStatus;
import com.landy.admin.domain.type.MaintenanceDeliveryChannel;
import com.landy.admin.domain.vo.MaintenanceQuoteCorrectionData;
import com.landy.admin.domain.vo.MaintenanceQuoteResponse;
import com.landy.admin.fixture.AdminSharedPostgres;
import com.landy.admin.global.config.AdminClockConfig;
import com.landy.admin.global.exception.AdminErrorCode;
import com.landy.admin.global.exception.AdminException;
import com.landy.admin.infra.persistence.AdminMaintenanceOwnerQueryRepository;
import com.landy.admin.infra.persistence.AdminMaintenancePhotoRepository;
import com.landy.admin.infra.persistence.AdminMaintenanceQuoteCorrectionRepository;
import com.landy.admin.infra.persistence.AdminMaintenanceQuoteOperationRepository;
import com.landy.admin.infra.persistence.AdminMaintenanceRequestOperationRepository;
import com.landy.admin.infra.persistence.AdminMaintenanceRequestQueryRepository;
import com.landy.admin.infra.persistence.AdminMaintenanceVendorContactQueryRepository;

/**
 * 관리자 집수리 매핑·조회·기록이 사용자 경로 코드 없이 실제 PostgreSQL과 Flyway 스키마에서 동작하는지 확인한다. 행은 사용자
 * 경로가 남기는 값으로 SQL 적재하고, 관리자 엔티티 전체를 스키마와 대조(validate)한다. 저장한 정정 이력 JSON의 바이트도 고정한다.
 */
@Testcontainers(disabledWithoutDocker = true)
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.NONE,
        classes = AdminMaintenancePostgresTest.App.class,
        properties = {
            "spring.config.import=classpath:landy-runtime.yml,classpath:admin-test.yml",
            "spring.flyway.enabled=true",
            "spring.jpa.hibernate.ddl-auto=validate"
        })
class AdminMaintenancePostgresTest {

    static final AdminSharedPostgres.Database POSTGRES = AdminSharedPostgres.newDatabase();

    static final ZoneId SEOUL = ZoneId.of("Asia/Seoul");
    static final LocalDateTime NOW = LocalDateTime.of(2026, 9, 17, 14, 0);

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry r) {
        r.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        r.add("spring.datasource.username", POSTGRES::getUsername);
        r.add("spring.datasource.password", POSTGRES::getPassword);
        r.add("spring.datasource.driver-class-name", () -> "org.postgresql.Driver");
    }

    @Autowired
    AdminMaintenanceQueryService adminMaintenanceQueryService;

    @Autowired
    AdminMaintenanceQuoteRecorder adminMaintenanceQuoteRecorder;

    @Autowired
    AdminMaintenanceQuoteCorrectionRecorder adminMaintenanceQuoteCorrectionRecorder;

    @Autowired
    AdminMaintenancePhotoReader adminMaintenancePhotoReader;

    @Autowired
    JdbcTemplate jdbc;

    long owner;
    long requestId;
    long quoteId;

    @BeforeEach
    void seed() {
        owner = jdbc.queryForObject(
                "insert into users (provider, email, user_status, notify_due, notify_overdue, notify_contract_expiry,"
                        + " created_at, updated_at) values ('GOOGLE', gen_random_uuid() || '@pg.test', 'VERIFIED',"
                        + " true, true, true, ?, ?) returning user_id",
                Long.class,
                ts(NOW.minusDays(1)),
                ts(NOW.minusDays(1)));
        long vendor = jdbc.queryForObject(
                "insert into maintenance_vendors (name, phone, categories, created_at, updated_at)"
                        + " values ('PG 업체', '010-PG', '[\"CLEANING\"]'::jsonb, ?, ?) returning vendor_id",
                Long.class,
                ts(NOW.minusDays(1)),
                ts(NOW.minusDays(1)));
        requestId = jdbc.queryForObject(
                "insert into maintenance_requests (user_id, category, description, preferred_timing,"
                        + " draft_vendor_ids, status, processing_status, submitted_at, created_at, updated_at)"
                        + " values (?, 'CLEANING', 'PG 청소 요청입니다', 'ASAP', '[]'::jsonb, 'SUBMITTED',"
                        + " 'WAITING', ?, ?, ?) returning request_id",
                Long.class,
                owner,
                ts(NOW.minusHours(4)),
                ts(NOW.minusHours(5)),
                ts(NOW.minusHours(4)));
        quoteId = jdbc.queryForObject(
                "insert into maintenance_quotes (request_id, vendor_id, vendor_name_snapshot, status, processing_status,"
                        + " created_at, updated_at) values (?, ?, 'PG 업체', 'PENDING_DISPATCH', 'WAITING', ?, ?)"
                        + " returning quote_id",
                Long.class,
                requestId,
                vendor,
                ts(NOW.minusHours(4)),
                ts(NOW.minusHours(4)));
        jdbc.update(
                "insert into maintenance_request_photos (request_id, user_id, storage_key, object_version_id,"
                        + " content_type, size_bytes, status, created_at, updated_at)"
                        + " values (?, ?, ?, 'v1', 'image/png', 10, 'READY', ?, ?)",
                requestId,
                owner,
                "maintenance/requests/" + requestId + "/a1",
                ts(NOW.minusHours(5)),
                ts(NOW.minusHours(5)));
    }

    @Test
    void recordedDeliveryReplyAndCorrectionAreReadBackByTheAdminQueriesInOneSnapshot() {
        adminMaintenanceQuoteRecorder.recordDelivery(70L, quoteId, NOW.minusHours(3), MaintenanceDeliveryChannel.PHONE);
        adminMaintenanceQuoteRecorder.recordResponse(71L, quoteId, response(100, 200));
        adminMaintenanceQuoteCorrectionRecorder.correct(
                72L, quoteId, new MaintenanceQuoteCorrectionData(0, "금액 입력 오류", response(300, 400)));

        AdminMaintenanceDetail detail = adminMaintenanceQueryService.detail(requestId);
        assertThat(detail.request().status()).isEqualTo(AdminMaintenanceRequestStatus.COLLECTING);
        assertThat(detail.request().closesAt()).isEqualTo(NOW.minusHours(3).plusHours(48));
        assertThat(detail.quotes()).singleElement().satisfies(item -> {
            assertThat(item.vendorPhone()).isEqualTo("010-PG");
            assertThat(item.quote().status()).isEqualTo(AdminMaintenanceQuoteStatus.RECEIVED);
            assertThat(item.quote().totalMinAmount()).isEqualTo(330L);
            assertThat(item.quote().revision()).isEqualTo(1);
            assertThat(item.quote().availableDates())
                    .containsExactly(LocalDate.of(2026, 9, 20), LocalDate.of(2026, 9, 21));
            assertThat(item.operatorNote()).isEqualTo("PRIVATE_NOTE");
        });
        assertThat(detail.photos())
                .singleElement()
                .satisfies(photo -> assertThat(photo.sizeBytes()).isEqualTo(10L));
        assertThat(adminMaintenanceQueryService.listCorrections(quoteId, 1, 20).items())
                .singleElement()
                .satisfies(correction -> {
                    assertThat(correction.before()).isEqualTo(response(100, 200));
                    assertThat(correction.after()).isEqualTo(response(300, 400));
                });
        // 저장 JSON은 Hibernate JSON 매퍼가 만든다. 날짜는 숫자 배열이고 null 회신 값도 키로 남는다.
        assertThat(jdbc.queryForObject(
                        "select before_response::text from maintenance_quote_corrections where quote_id=?",
                        String.class,
                        quoteId))
                .isEqualTo(snapshotJson(100, 200));
        assertThat(jdbc.queryForObject(
                        "select after_response::text from maintenance_quote_corrections where quote_id=?",
                        String.class,
                        quoteId))
                .isEqualTo(snapshotJson(300, 400));
        assertThat(jdbc.queryForObject(
                        "select available_dates::text from maintenance_quotes where quote_id=?", String.class, quoteId))
                .isEqualTo("[[2026, 9, 20], [2026, 9, 21]]");
    }

    @Test
    void listFiltersUseTheOwnerSubqueryAndEffectiveDeadlineOnPostgres() {
        jdbc.update(
                "update maintenance_requests set status='COLLECTING', collection_started_at=?, closes_at=?"
                        + " where request_id=?",
                ts(NOW.minusHours(50)),
                ts(NOW.minusHours(2)),
                requestId);

        AdminMaintenanceListResponse expired = adminMaintenanceQueryService.list(
                AdminMaintenanceRequestStatus.CLOSED,
                AdminMaintenanceQuoteStatus.EXPIRED,
                null,
                null,
                null,
                NOW.minusHours(5),
                NOW,
                1,
                100);
        assertThat(expired.requests()).extracting(r -> r.requestId()).containsExactly(requestId);
        assertThat(expired.requests().getFirst().counts().targetCount()).isEqualTo(1);
        assertThat(adminMaintenanceQueryService
                        .list(
                                AdminMaintenanceRequestStatus.CLOSED,
                                AdminMaintenanceQuoteStatus.EXPIRED,
                                null,
                                null,
                                null,
                                NOW.minusHours(5),
                                NOW,
                                Integer.MAX_VALUE,
                                100)
                        .totalElements())
                .isEqualTo(1);

        jdbc.update("update users set deleted_at=? where user_id=?", ts(NOW), owner);
        assertThat(adminMaintenanceQueryService
                        .list(
                                AdminMaintenanceRequestStatus.CLOSED,
                                AdminMaintenanceQuoteStatus.EXPIRED,
                                null,
                                null,
                                null,
                                NOW.minusHours(5),
                                NOW,
                                1,
                                100)
                        .requests())
                .isEmpty();
        assertThatThrownBy(() -> adminMaintenanceQueryService.detail(requestId))
                .isInstanceOfSatisfying(
                        AdminException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(AdminErrorCode.MAINTENANCE_REQUEST_NOT_FOUND));
    }

    @Test
    void viewablePhotoIsReadOnlyForSubmittedRequests() {
        long photoId = jdbc.queryForObject(
                "select photo_id from maintenance_request_photos where request_id=?", Long.class, requestId);
        assertThat(adminMaintenancePhotoReader.findViewable(requestId, photoId).getObjectVersionId())
                .isEqualTo("v1");
        jdbc.update("update maintenance_requests set status='DRAFT' where request_id=?", requestId);
        assertThatThrownBy(() -> adminMaintenancePhotoReader.findViewable(requestId, photoId))
                .isInstanceOfSatisfying(
                        AdminException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(AdminErrorCode.MAINTENANCE_REQUEST_NOT_FOUND));
    }

    MaintenanceQuoteResponse response(long min, long max) {
        return new MaintenanceQuoteResponse(
                AdminMaintenanceQuoteStatus.RECEIVED,
                AdminMaintenanceQuoteType.RANGE,
                NOW.minusHours(2),
                min,
                max,
                false,
                10L,
                20L,
                false,
                20L,
                30L,
                List.of(LocalDate.of(2026, 9, 21), LocalDate.of(2026, 9, 20)),
                "부가세 포함",
                null,
                "PRIVATE_NOTE");
    }

    /** PostgreSQL jsonb가 키를 정렬한 정정 전후 회신의 저장 문자열이다. */
    static String snapshotJson(long min, long max) {
        return "{\"status\": \"RECEIVED\", \"maxAmount\": " + max + ", \"minAmount\": " + min
                + ", \"quoteType\": \"RANGE\", \"conditions\": \"부가세 포함\", \"respondedAt\": [2026, 9, 17, 12, 0],"
                + " \"operatorNote\": \"PRIVATE_NOTE\", \"travelFeeMax\": 20, \"travelFeeMin\": 10,"
                + " \"declineReason\": null, \"availableDates\": [[2026, 9, 20], [2026, 9, 21]],"
                + " \"materialsFeeMax\": 30, \"materialsFeeMin\": 20, \"travelFeeIncluded\": false,"
                + " \"materialsFeeIncluded\": false}";
    }

    static Timestamp ts(LocalDateTime value) {
        return Timestamp.valueOf(value);
    }

    @SpringBootConfiguration
    @EnableAutoConfiguration
    @EntityScan(basePackageClasses = AdminMaintenanceRequestOperation.class)
    @EnableJpaRepositories(
            basePackageClasses = AdminMaintenanceRequestQueryRepository.class,
            includeFilters =
                    @ComponentScan.Filter(
                            type = FilterType.ASSIGNABLE_TYPE,
                            classes = {
                                AdminMaintenanceRequestQueryRepository.class,
                                AdminMaintenanceRequestOperationRepository.class,
                                AdminMaintenanceQuoteOperationRepository.class,
                                AdminMaintenanceQuoteCorrectionRepository.class,
                                AdminMaintenanceVendorContactQueryRepository.class,
                                AdminMaintenancePhotoRepository.class,
                                AdminMaintenanceOwnerQueryRepository.class
                            }))
    @Import({
        AdminMaintenanceQueryService.class,
        AdminMaintenanceDetailReader.class,
        AdminMaintenanceListReader.class,
        AdminMaintenanceQuoteAccessValidator.class,
        AdminMaintenanceCorrectionReader.class,
        AdminMaintenanceOperationTargetLoader.class,
        AdminMaintenanceQuoteRecorder.class,
        AdminMaintenanceQuoteCorrectionRecorder.class,
        AdminMaintenancePhotoReader.class
    })
    static class App {

        @Bean(name = AdminClockConfig.ADMIN_CLOCK, defaultCandidate = false)
        Clock adminClock() {
            return Clock.fixed(NOW.atZone(SEOUL).toInstant(), SEOUL);
        }
    }
}
