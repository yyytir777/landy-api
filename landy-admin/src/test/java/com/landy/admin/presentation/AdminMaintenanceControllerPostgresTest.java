package com.landy.admin.presentation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Clock;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;

import jakarta.persistence.EntityManager;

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
import org.springframework.test.web.servlet.ResultActions;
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
 * 관리자 집수리 경로의 인가와 요청 형식·값 검증이 기록 작업 전에 끝나는지 HTTP로 확인한다. 응답 본문 바이트는
 * {@link AdminMaintenanceHttpGoldenPostgresTest}가, 기록 결과를 사용자 경로가 읽는 계약은 coreContractTest가 고정한다.
 */
// 집수리 업체 원장(maintenance_vendors)처럼 관리자가 일부 컬럼만 매핑한 테이블에 행을 심으므로 운영과 같은 Flyway 스키마를 쓴다.
@Testcontainers(disabledWithoutDocker = true)
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@SpringBootTest(
        classes = AdminApplication.class,
        properties = {"spring.flyway.enabled=true", "spring.jpa.hibernate.ddl-auto=validate"})
@Import(AdminFirebaseTestConfiguration.class)
@Transactional
class AdminMaintenanceControllerPostgresTest {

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
    private static final long ADMIN = 910L;
    private static final long OWNER = 911L;

    // 관리자 기한 계산·토큰 검증 시각을 고정한다.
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
    String ownerBearer;

    static Clock fixedClock() {
        return Clock.fixed(NOW.atZone(SEOUL).toInstant(), SEOUL);
    }

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.webAppContextSetup(webApplicationContext)
                .addFilter(new PerRequestPersistenceContextFilter(entityManager))
                .build();
        AdminMaintenanceSqlFixture rows = new AdminMaintenanceSqlFixture(jdbc, NOW.minusDays(1));
        rows.user(ADMIN, "ADMIN", null);
        rows.user(OWNER, "USER", null);
        rows.vendor(821, "청소 업체", "010-PRIVATE");
        rows.request(721, OWNER, "SUBMITTED", "CLEANING", "청소 요청 요청 설명입니다", "ASAP", NOW.minusHours(1));
        rows.quote(621, 721, 821, "청소 업체", "PENDING_DISPATCH");
        adminBearer = "Bearer " + adminJwtCodec.issue(ADMIN).accessToken();
        ownerBearer = "Bearer " + adminJwtCodec.issue(OWNER).accessToken();
    }

    @Test
    void bothProcessingRoutesRejectInvalidInputBeforeRecording() throws Exception {
        for (String path : List.of(
                "/v1/admin/maintenance-requests/721/processing", "/v1/admin/maintenance-quotes/621/processing")) {
            perform(patch(path).content("{\"status\":\"REJECTED\",\"reason\":\"   \"}"))
                    .andExpect(status().isUnprocessableEntity())
                    .andExpect(jsonPath("$.type").value("/problems/maintenance-validation-failed"));
            perform(patch(path).content("{\"status\":\"DELAYED\"}")).andExpect(status().isUnprocessableEntity());
            perform(patch(path).content("{\"status\":\"WAITING\",\"reason\":\"대기 사유\"}"))
                    .andExpect(status().isUnprocessableEntity());
            perform(patch(path).content("{}")).andExpect(status().isBadRequest());
            perform(patch(path).content("{\"status\":\"REJECTED\",\"reason\":\"" + "x".repeat(1001) + "\"}"))
                    .andExpect(status().isBadRequest());
            perform(patch(path).content("{\"status\":\"PAUSED\"}")).andExpect(status().isBadRequest());
        }
        assertThat(jdbc.queryForObject(
                        "select processing_updated_at from maintenance_requests where request_id=721", Object.class))
                .isNull();
    }

    @Test
    void deliveryAndResponseValidateTheBodyBeforeLocking() throws Exception {
        String path = "/v1/admin/maintenance-quotes/621/delivery";
        perform(put(path).content("{\"deliveryChannel\":\"PHONE\"}")).andExpect(status().isBadRequest());
        perform(put(path).content("{\"sentAt\":\"" + NOW + "\",\"deliveryChannel\":\"FAX\"}"))
                .andExpect(status().isBadRequest());
        perform(put(path).content("{\"sentAt\":\"" + NOW.plusMinutes(1) + "\",\"deliveryChannel\":\"PHONE\"}"))
                .andExpect(status().isUnprocessableEntity());
        perform(put("/v1/admin/maintenance-quotes/0/delivery").content(delivery()))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.type").value("/problems/path-variable-invalid"));
        String response = "/v1/admin/maintenance-quotes/621/response";
        perform(put(response).content("{\"status\":\"RECEIVED\",\"respondedAt\":\"" + NOW + "\"}"))
                .andExpect(status().isUnprocessableEntity());
        perform(put(response)
                        .content("{\"status\":\"RECEIVED\",\"quoteType\":\"RANGE\",\"respondedAt\":\"" + NOW
                                + "\",\"minAmount\":1,\"maxAmount\":2,\"availableDates\":["
                                + "\"2026-09-20\",".repeat(30)
                                + "\"2026-09-21\"]}"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void correctionValidatesTheEnvelopeAndTheNestedResponse() throws Exception {
        String path = "/v1/admin/maintenance-quotes/621/corrections";
        String valid = "{\"expectedRevision\":0,\"reason\":\"입력 오류\",\"response\":" + response(300, 400) + "}";
        for (String invalid : List.of(
                valid.replace("\"expectedRevision\":0,", ""),
                valid.replace("\"expectedRevision\":0", "\"expectedRevision\":-1"),
                valid.replace("입력 오류", "   "),
                valid.replace("입력 오류", "x".repeat(1001)),
                "{\"expectedRevision\":0,\"reason\":\"입력 오류\"}",
                "{\"expectedRevision\":0,\"reason\":\"입력 오류\",\"response\":{}}")) {
            perform(post(path).content(invalid)).andExpect(status().isBadRequest());
        }
        perform(post(path).content(valid.replace(response(300, 400), response(500, 400))))
                .andExpect(status().isUnprocessableEntity());
        perform(get(path).param("page", "0")).andExpect(status().isBadRequest());
        perform(get(path).param("size", "0")).andExpect(status().isBadRequest());
        perform(get(path).param("page", "one")).andExpect(status().isBadRequest());
        perform(get("/v1/admin/maintenance-quotes/0/corrections")).andExpect(status().isBadRequest());
        // 수집 전 견적은 정정할 회신이 없다.
        perform(post(path).content(valid)).andExpect(status().isConflict());
    }

    private ResultActions perform(MockHttpServletRequestBuilder request) throws Exception {
        return mockMvc.perform(
                request.header(HttpHeaders.AUTHORIZATION, adminBearer).contentType(MediaType.APPLICATION_JSON));
    }

    private String delivery() {
        return "{\"sentAt\":\"" + NOW.minusMinutes(30) + "\",\"deliveryChannel\":\"PHONE\"}";
    }

    private String response(long min, long max) {
        return """
                {"status":"RECEIVED","quoteType":"RANGE","respondedAt":"%s","minAmount":%d,"maxAmount":%d,\
                "travelFeeIncluded":true,"materialsFeeIncluded":true}""".formatted(NOW.minusMinutes(10), min, max);
    }
}
