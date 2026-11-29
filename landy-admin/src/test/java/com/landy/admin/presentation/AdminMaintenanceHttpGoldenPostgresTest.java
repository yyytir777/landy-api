package com.landy.admin.presentation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.LocalDateTime;
import java.time.ZoneId;

import jakarta.persistence.EntityManager;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.convention.TestBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.context.WebApplicationContext;
import org.testcontainers.junit.jupiter.Testcontainers;

import com.landy.admin.AdminApplication;
import com.landy.admin.fixture.AdminFirebaseTestConfiguration;
import com.landy.admin.fixture.AdminMaintenanceSqlFixture;
import com.landy.admin.fixture.AdminSharedPostgres;
import com.landy.admin.fixture.PerRequestPersistenceContextFilter;
import com.landy.admin.global.auth.AdminJwtCodec;
import com.landy.admin.global.config.AdminClockConfig;

/**
 * 관리자 집수리 HTTP 응답을 바이트 단위로 고정한다. 기대값은 관리자가 core 응답 DTO·조립을 쓰던 구현에서 같은 요청으로 캡처했다.
 *
 * <p>목록·상세·사진 열람·정정 이력과 운영 기록 뒤의 상세, 대표 오류의 problem 본문을 요청 순서대로 비교한다. 상태 코드와
 * Content-Type, 필드 순서, null 생략까지 같아야 한다. 데이터는 SQL로 고정 ID에 적재하고 관리자 Clock을 고정해 기한 계산을
 * 결정적으로 만든다. 사진 열람 URL은 서명 시각·서명값만 자리표시로 바꿔 비교한다.
 */
// 집수리 업체 원장(maintenance_vendors)처럼 관리자가 일부 컬럼만 매핑한 테이블에 행을 심으므로 운영과 같은 Flyway 스키마를 쓴다.
@Testcontainers(disabledWithoutDocker = true)
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@SpringBootTest(
        classes = AdminApplication.class,
        properties = {"spring.flyway.enabled=true", "spring.jpa.hibernate.ddl-auto=validate"})
@Import(AdminFirebaseTestConfiguration.class)
@Transactional
class AdminMaintenanceHttpGoldenPostgresTest {

    static final AdminSharedPostgres.Database POSTGRES = AdminSharedPostgres.newDatabase();

    @DynamicPropertySource
    static void postgres(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
        registry.add("spring.datasource.driver-class-name", () -> "org.postgresql.Driver");
    }

    private static final ZoneId SEOUL = ZoneId.of("Asia/Seoul");
    private static final LocalDateTime NOW = LocalDateTime.of(2026, 9, 17, 14, 0);
    private static final Path GOLDEN = Path.of("src/test/resources/maintenance-golden");
    private static final long ADMIN = 900L;
    private static final long OWNER = 901L;
    private static final long DELETED_OWNER = 902L;

    // 관리자 기한 계산·감사 시각·토큰 검증 시각을 고정한다.
    @TestBean(name = AdminClockConfig.ADMIN_CLOCK, methodName = "fixedClock")
    Clock adminClock;

    @Autowired
    WebApplicationContext webApplicationContext;

    @Autowired
    EntityManager entityManager;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    AdminJwtCodec adminJwtCodec;

    MockMvc mockMvc;
    String adminBearer;

    static Clock fixedClock() {
        return Clock.fixed(NOW.atZone(SEOUL).toInstant(), SEOUL);
    }

    // 사진 열람 URL 서명은 기본 AWS 자격 증명 체인을 쓰므로 환경과 무관한 정적 값을 시스템 속성으로 먼저 둔다.
    @BeforeAll
    static void awsCredentials() {
        System.setProperty("aws.accessKeyId", "golden-access-key");
        System.setProperty("aws.secretAccessKey", "golden-secret-key");
    }

    @AfterAll
    static void clearAwsCredentials() {
        System.clearProperty("aws.accessKeyId");
        System.clearProperty("aws.secretAccessKey");
    }

    @BeforeEach
    void setUp() {
        // 관리자 매핑과 사용자 경로 매핑이 같은 행을 다루므로 요청마다 운영처럼 새 영속성 컨텍스트를 쓴다.
        mockMvc = MockMvcBuilders.webAppContextSetup(webApplicationContext)
                .addFilter(new PerRequestPersistenceContextFilter(entityManager))
                .build();
        seed();
        adminBearer = "Bearer " + adminJwtCodec.issue(ADMIN).accessToken();
    }

    @Test
    void listResponsesAndQueryErrors() throws Exception {
        golden("list-default", get("/v1/admin/maintenance-requests"));
        golden("list-status-closed", get("/v1/admin/maintenance-requests").param("status", "CLOSED"));
        golden("list-status-collecting", get("/v1/admin/maintenance-requests").param("status", "COLLECTING"));
        golden("list-status-draft", get("/v1/admin/maintenance-requests").param("status", "DRAFT"));
        golden("list-quote-expired", get("/v1/admin/maintenance-requests").param("quoteStatus", "EXPIRED"));
        golden("list-quote-closed", get("/v1/admin/maintenance-requests").param("quoteStatus", "CLOSED"));
        golden("list-quote-waiting", get("/v1/admin/maintenance-requests").param("quoteStatus", "WAITING"));
        golden(
                "list-quote-pending-dispatch",
                get("/v1/admin/maintenance-requests").param("quoteStatus", "PENDING_DISPATCH"));
        golden("list-quote-received", get("/v1/admin/maintenance-requests").param("quoteStatus", "RECEIVED"));
        golden("list-processing-waiting", get("/v1/admin/maintenance-requests").param("processingStatus", "WAITING"));
        golden("list-processing-delayed", get("/v1/admin/maintenance-requests").param("processingStatus", "DELAYED"));
        golden("list-processing-rejected", get("/v1/admin/maintenance-requests").param("processingStatus", "REJECTED"));
        golden(
                "list-vendor-processing-waiting",
                get("/v1/admin/maintenance-requests").param("vendorProcessingStatus", "WAITING"));
        golden(
                "list-vendor-processing-delayed",
                get("/v1/admin/maintenance-requests").param("vendorProcessingStatus", "DELAYED"));
        golden(
                "list-vendor-processing-rejected",
                get("/v1/admin/maintenance-requests").param("vendorProcessingStatus", "REJECTED"));
        golden(
                "list-category-and-period",
                get("/v1/admin/maintenance-requests")
                        .param("category", "CLEANING")
                        .param("submittedFrom", NOW.minusHours(30).toString())
                        .param("submittedTo", NOW.minusHours(10).toString()));
        golden(
                "list-second-page",
                get("/v1/admin/maintenance-requests").param("page", "2").param("size", "2"));
        golden(
                "list-offset-overflow",
                get("/v1/admin/maintenance-requests")
                        .param("page", "2147483647")
                        .param("size", "100"));
        golden("list-size-too-large", get("/v1/admin/maintenance-requests").param("size", "101"));
        golden("list-page-zero", get("/v1/admin/maintenance-requests").param("page", "0"));
        golden(
                "list-period-reversed",
                get("/v1/admin/maintenance-requests")
                        .param("submittedFrom", NOW.toString())
                        .param("submittedTo", NOW.toString()));
        golden("list-status-unknown", get("/v1/admin/maintenance-requests").param("status", "OPEN"));
    }

    @Test
    void detailResponsesAndVisibilityErrors() throws Exception {
        golden("detail-collecting", get("/v1/admin/maintenance-requests/701"));
        golden("detail-expired-before-scheduler", get("/v1/admin/maintenance-requests/702"));
        golden("detail-rejected", get("/v1/admin/maintenance-requests/703"));
        golden("detail-manual-closed", get("/v1/admin/maintenance-requests/704"));
        golden("detail-submitted", get("/v1/admin/maintenance-requests/708"));
        golden("detail-draft", get("/v1/admin/maintenance-requests/705"));
        golden("detail-deleted-owner", get("/v1/admin/maintenance-requests/706"));
        golden("detail-deleted-request", get("/v1/admin/maintenance-requests/707"));
        golden("detail-missing", get("/v1/admin/maintenance-requests/9999"));
        golden("detail-non-positive", get("/v1/admin/maintenance-requests/0"));
    }

    @Test
    void photoViewUrlAndHiddenPhotos() throws Exception {
        golden("photo-view-ready", get("/v1/admin/maintenance-requests/701/photos/501/view-url"));
        golden("photo-view-unversioned", get("/v1/admin/maintenance-requests/701/photos/504/view-url"));
        golden("photo-view-uploading", get("/v1/admin/maintenance-requests/701/photos/502/view-url"));
        golden("photo-view-deleted", get("/v1/admin/maintenance-requests/701/photos/503/view-url"));
        golden("photo-view-foreign", get("/v1/admin/maintenance-requests/702/photos/501/view-url"));
        golden("photo-view-missing", get("/v1/admin/maintenance-requests/701/photos/9999/view-url"));
        golden("photo-view-draft", get("/v1/admin/maintenance-requests/705/photos/506/view-url"));
        golden("photo-view-deleted-request", get("/v1/admin/maintenance-requests/707/photos/501/view-url"));
    }

    @Test
    void operatorWritesReturnTheReloadedDetail() throws Exception {
        String sentAt = NOW.minusMinutes(30).toString();
        golden(
                "write-response-before-delivery",
                put("/v1/admin/maintenance-quotes/614/response").content(response(sentAt, 100000, 150000)));
        golden(
                "write-delivery",
                put("/v1/admin/maintenance-quotes/614/delivery")
                        .content("{\"sentAt\":\"" + sentAt + "\",\"deliveryChannel\":\"PHONE\"}"));
        golden(
                "write-delivery-retry",
                put("/v1/admin/maintenance-quotes/614/delivery")
                        .content("{\"sentAt\":\"" + sentAt + "\",\"deliveryChannel\":\"PHONE\"}"));
        golden(
                "write-delivery-changed-channel",
                put("/v1/admin/maintenance-quotes/614/delivery")
                        .content("{\"sentAt\":\"" + sentAt + "\",\"deliveryChannel\":\"SMS\"}"));
        golden(
                "write-delivery-missing-quote",
                put("/v1/admin/maintenance-quotes/9999/delivery")
                        .content("{\"sentAt\":\"" + sentAt + "\",\"deliveryChannel\":\"PHONE\"}"));
        golden(
                "write-response-invalid-range",
                put("/v1/admin/maintenance-quotes/614/response").content(response(sentAt, 200000, 100000)));
        golden(
                "write-response",
                put("/v1/admin/maintenance-quotes/614/response").content(response(sentAt, 100000, 150000)));
        golden(
                "write-request-processing-blank-rejection",
                patch("/v1/admin/maintenance-requests/708/processing")
                        .content("{\"status\":\"REJECTED\",\"reason\":\"   \"}"));
        golden(
                "write-request-processing-delayed",
                patch("/v1/admin/maintenance-requests/708/processing")
                        .content("{\"status\":\"DELAYED\",\"reason\":\"현장 정보 확인\",\"closesAt\":\"" + NOW.plusHours(72)
                                + "\"}"));
        golden(
                "write-quote-processing-delayed",
                patch("/v1/admin/maintenance-quotes/615/processing")
                        .content("{\"status\":\"DELAYED\",\"reason\":\"업체 일정 확인\",\"closesAt\":\"" + NOW.plusHours(80)
                                + "\"}"));
        golden(
                "write-quote-processing-received",
                patch("/v1/admin/maintenance-quotes/614/processing").content("{\"status\":\"WAITING\"}"));
        golden(
                "write-correction",
                post("/v1/admin/maintenance-quotes/614/corrections")
                        .content(correction(0, "금액 입력 오류", sentAt, 120000, 180000)));
        golden(
                "write-correction-retry",
                post("/v1/admin/maintenance-quotes/614/corrections")
                        .content(correction(0, "금액 입력 오류", sentAt, 120000, 180000)));
        golden(
                "write-correction-stale",
                post("/v1/admin/maintenance-quotes/614/corrections")
                        .content(correction(0, "다른 사유", sentAt, 130000, 190000)));
        golden(
                "write-correction-second",
                post("/v1/admin/maintenance-quotes/614/corrections")
                        .content(correction(1, "업체 재확인", sentAt, 90000, 140000)));
        golden("corrections-list", get("/v1/admin/maintenance-quotes/614/corrections"));
        golden(
                "corrections-first-page",
                get("/v1/admin/maintenance-quotes/614/corrections")
                        .param("page", "1")
                        .param("size", "1"));
        golden(
                "corrections-offset-overflow",
                get("/v1/admin/maintenance-quotes/614/corrections")
                        .param("page", "2147483647")
                        .param("size", "100"));
        golden(
                "corrections-size-too-large",
                get("/v1/admin/maintenance-quotes/614/corrections").param("size", "101"));
        golden("corrections-missing-quote", get("/v1/admin/maintenance-quotes/9999/corrections"));
        golden("corrections-draft-request", get("/v1/admin/maintenance-quotes/616/corrections"));
        golden(
                "write-request-rejection",
                patch("/v1/admin/maintenance-requests/701/processing")
                        .content("{\"status\":\"REJECTED\",\"reason\":\"요청 범위 확인 불가\"}"));
        golden(
                "write-delivery-after-rejection",
                put("/v1/admin/maintenance-quotes/603/delivery")
                        .content("{\"sentAt\":\"" + sentAt + "\",\"deliveryChannel\":\"PHONE\"}"));
        golden(
                "write-delivery-expired",
                put("/v1/admin/maintenance-quotes/606/delivery")
                        .content("{\"sentAt\":\"" + NOW.minusHours(2) + "\",\"deliveryChannel\":\"PHONE\"}"));
        golden("detail-after-expiry-write", get("/v1/admin/maintenance-requests/702"));
    }

    private String response(String respondedAt, long min, long max) {
        return """
                {"status":"RECEIVED","quoteType":"RANGE","respondedAt":"%s","minAmount":%d,"maxAmount":%d,\
                "travelFeeIncluded":false,"travelFeeMin":10000,"travelFeeMax":20000,"materialsFeeIncluded":true,\
                "availableDates":["2026-09-21","2026-09-20","2026-09-21"],"conditions":"부가세 별도",\
                "operatorNote":"내부 메모"}""".formatted(respondedAt, min, max);
    }

    private String correction(int revision, String reason, String respondedAt, long min, long max) {
        return "{\"expectedRevision\":" + revision + ",\"reason\":\"" + reason + "\",\"response\":"
                + response(respondedAt, min, max) + "}";
    }

    private void golden(String name, MockHttpServletRequestBuilder request) throws Exception {
        MvcResult result = mockMvc.perform(
                        request.header(HttpHeaders.AUTHORIZATION, adminBearer).contentType(MediaType.APPLICATION_JSON))
                .andReturn();
        String actual = "HTTP " + result.getResponse().getStatus() + "\n"
                + "Content-Type: " + result.getResponse().getContentType() + "\n"
                + normalize(result.getResponse().getContentAsString(StandardCharsets.UTF_8)) + "\n";
        assertThat(actual).as(name).isEqualTo(read(GOLDEN.resolve(name + ".txt")));
    }

    private static String read(Path file) throws IOException {
        assertThat(file).as("기대 응답 파일").exists();
        return Files.readString(file, StandardCharsets.UTF_8);
    }

    /** 서명 시각에 따라 바뀌는 presigned URL 값만 자리표시로 바꾼다. 경로·버전·응답 헤더 지정과 만료 길이는 그대로 비교한다. */
    private static String normalize(String body) {
        return body.replaceAll("X-Amz-Date=[0-9TZ]+", "X-Amz-Date={date}")
                .replaceAll("X-Amz-Credential=[^&\"]+", "X-Amz-Credential={credential}")
                .replaceAll("X-Amz-Signature=[0-9a-f]+", "X-Amz-Signature={signature}");
    }

    private void seed() {
        AdminMaintenanceSqlFixture rows = new AdminMaintenanceSqlFixture(jdbc, NOW.minusHours(60));
        rows.user(ADMIN, "ADMIN", null);
        rows.user(OWNER, "USER", null);
        rows.user(DELETED_OWNER, "USER", NOW.minusDays(1));
        rows.vendor(801, "가 청소", "010-1111-2222");
        rows.vendor(802, "나 청소", null);
        rows.vendor(803, "다 청소", "010-3333-4444");
        rows.vendor(804, "라 청소", "010-5555-6666");
        // 같은 요청에 업체당 견적은 하나다(uq_maintenance_quotes_request_vendor). 2호점은 같은 연락처의 다른 업체 행이다.
        rows.vendor(805, "가 청소 2호점", "010-1111-2222");

        // 모집 중: 요청 지연 처리, 회신·대기·미전달·거절·현장 확인 견적과 첨부 사진.
        rows.request(701, OWNER, "COLLECTING", "CLEANING", "주방 청소 요청 설명입니다", "ASAP", NOW.minusHours(10));
        jdbc.update(
                "update maintenance_requests set property_id=55, address_snapshot='서울 강남구 테헤란로 1',"
                        + " latitude=37.5, longitude=127.03, location_detail='101동 1001호', collection_started_at=?,"
                        + " closes_at=?, processing_status='DELAYED', processing_reason='현장 확인',"
                        + " processing_closes_at=?, processing_updated_at=?, processing_updated_by_user_id=70"
                        + " where request_id=701",
                AdminMaintenanceSqlFixture.ts(NOW.minusHours(9)),
                AdminMaintenanceSqlFixture.ts(NOW.plusHours(39)),
                AdminMaintenanceSqlFixture.ts(NOW.plusHours(39)),
                AdminMaintenanceSqlFixture.ts(NOW.minusHours(1)));
        rows.quote(601, 701, 801, "가 청소", "RECEIVED");
        jdbc.update(
                "update maintenance_quotes set sent_at=?, sent_by_user_id=70, delivery_channel='PHONE', responded_at=?,"
                        + " recorded_at=?, recorded_by_user_id=71, entry_source='OPERATOR', quote_type='RANGE',"
                        + " min_amount=100000, max_amount=150000, travel_fee_included=false, travel_fee_min=10000,"
                        + " travel_fee_max=20000, materials_fee_included=true,"
                        + " available_dates=JSON '[\"2026-09-20\",\"2026-09-21\"]', conditions='부가세 별도',"
                        + " operator_note='내부 메모', processing_status=null where quote_id=601",
                AdminMaintenanceSqlFixture.ts(NOW.minusHours(9)),
                AdminMaintenanceSqlFixture.ts(NOW.minusHours(3)),
                AdminMaintenanceSqlFixture.ts(NOW.minusHours(2)));
        rows.quote(602, 701, 802, "나 청소", "WAITING");
        jdbc.update(
                "update maintenance_quotes set sent_at=?, sent_by_user_id=70, delivery_channel='SMS',"
                        + " processing_status='DELAYED', processing_reason='업체 일정', processing_closes_at=?,"
                        + " processing_updated_at=?, processing_updated_by_user_id=72 where quote_id=602",
                AdminMaintenanceSqlFixture.ts(NOW.minusHours(9)),
                AdminMaintenanceSqlFixture.ts(NOW.plusHours(39)),
                AdminMaintenanceSqlFixture.ts(NOW.minusHours(1)));
        rows.quote(603, 701, 803, "다 청소", "PENDING_DISPATCH");
        jdbc.update("update maintenance_quotes set processing_status=null where quote_id=603");
        rows.quote(604, 701, 804, "라 청소", "DECLINED");
        jdbc.update(
                "update maintenance_quotes set sent_at=?, sent_by_user_id=70, delivery_channel='MESSENGER',"
                        + " responded_at=?, recorded_at=?, recorded_by_user_id=71, entry_source='OPERATOR',"
                        + " decline_reason='작업 불가', processing_status=null where quote_id=604",
                AdminMaintenanceSqlFixture.ts(NOW.minusHours(9)),
                AdminMaintenanceSqlFixture.ts(NOW.minusHours(4)),
                AdminMaintenanceSqlFixture.ts(NOW.minusHours(2)));
        rows.quote(605, 701, 805, "가 청소 2호점", "RECEIVED");
        jdbc.update(
                "update maintenance_quotes set sent_at=?, sent_by_user_id=70, delivery_channel='OTHER', responded_at=?,"
                        + " recorded_at=?, recorded_by_user_id=71, entry_source='OPERATOR',"
                        + " quote_type='SITE_VISIT_REQUIRED', travel_fee_included=true, revision=2, corrected_at=?,"
                        + " processing_status=null where quote_id=605",
                AdminMaintenanceSqlFixture.ts(NOW.minusHours(9)),
                AdminMaintenanceSqlFixture.ts(NOW.minusHours(5)),
                AdminMaintenanceSqlFixture.ts(NOW.minusHours(4)),
                AdminMaintenanceSqlFixture.ts(NOW.minusHours(3)));
        rows.photo(
                501,
                701,
                OWNER,
                "READY",
                "maintenance/requests/701/a1",
                "version-1",
                "image/jpeg",
                12345,
                NOW.minusHours(11),
                null);
        rows.photo(
                502,
                701,
                OWNER,
                "UPLOADING",
                "maintenance/requests/701/a2",
                null,
                "image/png",
                10,
                NOW.minusHours(11),
                null);
        rows.photo(
                503,
                701,
                OWNER,
                "READY",
                "maintenance/requests/701/a3",
                "version-3",
                "image/png",
                11,
                NOW.minusHours(11),
                NOW);
        rows.photo(
                504,
                701,
                OWNER,
                "READY",
                "maintenance/requests/701/a4",
                null,
                "image/png",
                999,
                NOW.minusHours(11).plusMinutes(1),
                null);
        rows.photo(
                505,
                701,
                OWNER,
                "PURGE_PENDING",
                "maintenance/requests/701/a5",
                null,
                "image/png",
                12,
                NOW.minusHours(11),
                NOW);

        // 기한이 한 시간 전에 지났지만 만료 배치가 아직 저장하지 않은 모집 요청.
        rows.request(702, OWNER, "COLLECTING", "PLUMBING", "배관 수리 요청 설명입니다", "FLEXIBLE", NOW.minusHours(50));
        jdbc.update(
                "update maintenance_requests set collection_started_at=?, closes_at=?, processing_status='WAITING'"
                        + " where request_id=702",
                AdminMaintenanceSqlFixture.ts(NOW.minusHours(49)),
                AdminMaintenanceSqlFixture.ts(NOW.minusHours(1)));
        rows.quote(606, 702, 801, "가 청소", "PENDING_DISPATCH");
        jdbc.update(
                "update maintenance_quotes set processing_status='DELAYED', processing_reason='연락 지연',"
                        + " processing_updated_at=? where quote_id=606",
                AdminMaintenanceSqlFixture.ts(NOW.minusHours(20)));
        rows.quote(607, 702, 802, "나 청소", "WAITING");
        jdbc.update(
                "update maintenance_quotes set sent_at=?, sent_by_user_id=70, delivery_channel='PHONE',"
                        + " processing_status=null where quote_id=607",
                AdminMaintenanceSqlFixture.ts(NOW.minusHours(49)));
        rows.quote(608, 702, 803, "다 청소", "RECEIVED");
        jdbc.update(
                "update maintenance_quotes set sent_at=?, sent_by_user_id=70, delivery_channel='PHONE', responded_at=?,"
                        + " recorded_at=?, recorded_by_user_id=71, entry_source='OPERATOR', quote_type='RANGE',"
                        + " min_amount=50000, max_amount=70000, processing_status=null where quote_id=608",
                AdminMaintenanceSqlFixture.ts(NOW.minusHours(49)),
                AdminMaintenanceSqlFixture.ts(NOW.minusHours(10)),
                AdminMaintenanceSqlFixture.ts(NOW.minusHours(9)));

        // 운영자가 반려한 요청: 미회신 견적은 반려로 종료되고 업체별 반려 사유가 남는다.
        rows.request(703, OWNER, "CLOSED", "ELECTRICAL", "전기 점검 요청 설명입니다", "THIS_WEEK", NOW.minusHours(30));
        jdbc.update(
                "update maintenance_requests set closed_at=?, close_reason='REJECTED', processing_status='REJECTED',"
                        + " processing_reason='접수 범위 외', processing_updated_at=?, processing_updated_by_user_id=70"
                        + " where request_id=703",
                AdminMaintenanceSqlFixture.ts(NOW.minusHours(2)),
                AdminMaintenanceSqlFixture.ts(NOW.minusHours(2)));
        rows.quote(609, 703, 801, "가 청소", "CLOSED");
        jdbc.update(
                "update maintenance_quotes set processing_status='REJECTED', processing_reason='접수 범위 외',"
                        + " processing_updated_at=? where quote_id=609",
                AdminMaintenanceSqlFixture.ts(NOW.minusHours(2)));
        rows.quote(611, 703, 802, "나 청소", "CLOSED");
        jdbc.update(
                "update maintenance_quotes set processing_status='REJECTED', processing_reason='업체 개별 사유',"
                        + " processing_updated_at=? where quote_id=611",
                AdminMaintenanceSqlFixture.ts(NOW.minusHours(3)));

        // 임대인이 직접 마감한 요청.
        rows.request(704, OWNER, "CLOSED", "CLEANING", "입주 청소 요청 설명입니다", "NEXT_WEEK", NOW.minusHours(26));
        jdbc.update(
                "update maintenance_requests set collection_started_at=?, closes_at=?, closed_at=?,"
                        + " close_reason='MANUAL', processing_status=null where request_id=704",
                AdminMaintenanceSqlFixture.ts(NOW.minusHours(25)),
                AdminMaintenanceSqlFixture.ts(NOW.plusHours(23)),
                AdminMaintenanceSqlFixture.ts(NOW.minusHours(5)));
        rows.quote(612, 704, 801, "가 청소", "CLOSED");
        jdbc.update("update maintenance_quotes set processing_status=null where quote_id=612");
        rows.quote(613, 704, 803, "다 청소", "RECEIVED");
        jdbc.update(
                "update maintenance_quotes set sent_at=?, sent_by_user_id=70, delivery_channel='PHONE', responded_at=?,"
                        + " recorded_at=?, recorded_by_user_id=71, entry_source='OPERATOR', quote_type='RANGE',"
                        + " min_amount=80000, max_amount=90000, travel_fee_included=true,"
                        + " materials_fee_included=false, materials_fee_min=5000, materials_fee_max=7000,"
                        + " processing_status=null where quote_id=613",
                AdminMaintenanceSqlFixture.ts(NOW.minusHours(25)),
                AdminMaintenanceSqlFixture.ts(NOW.minusHours(6)),
                AdminMaintenanceSqlFixture.ts(NOW.minusHours(5)));

        // 목록·상세·운영 기록에서 제외할 초안, 탈퇴 소유자 요청, 삭제 요청.
        rows.request(705, OWNER, "DRAFT", "CLEANING", "작성 중 요청 설명입니다", "ASAP", null);
        jdbc.update("update maintenance_requests set processing_status=null where request_id=705");
        rows.quote(616, 705, 801, "가 청소", "PENDING_DISPATCH");
        rows.photo(
                506,
                705,
                OWNER,
                "READY",
                "maintenance/requests/705/b1",
                null,
                "image/png",
                13,
                NOW.minusHours(1),
                null);
        rows.request(706, DELETED_OWNER, "SUBMITTED", "CLEANING", "탈퇴 소유자 요청 설명입니다", "ASAP", NOW.minusHours(5));
        rows.request(707, OWNER, "SUBMITTED", "CLEANING", "삭제 요청 요청 설명입니다", "ASAP", NOW.minusHours(4));
        jdbc.update(
                "update maintenance_requests set deleted_at=? where request_id=707",
                AdminMaintenanceSqlFixture.ts(NOW.minusHours(3)));

        // 운영 기록 대상: 제출 직후 처리 상태가 비어 있는 요청과 미전달 견적 두 건.
        rows.request(708, OWNER, "SUBMITTED", "APPLIANCE", "에어컨 청소 요청 설명입니다", "ASAP", NOW.minusHours(1));
        jdbc.update("update maintenance_requests set processing_status=null where request_id=708");
        rows.quote(614, 708, 803, "다 청소", "PENDING_DISPATCH");
        rows.quote(615, 708, 804, "라 청소", "PENDING_DISPATCH");
    }
}
