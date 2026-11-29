package com.landy.admin.presentation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Clock;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;

import jakarta.persistence.EntityManager;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.context.WebApplicationContext;

import tools.jackson.databind.ObjectMapper;

import com.landy.admin.AdminCoreContractApplication;
import com.landy.admin.fixture.PerRequestPersistenceContextFilter;
import com.landy.admin.global.config.AdminClockConfig;
import com.landy.core.auth.application.dto.JwtPayload;
import com.landy.core.auth.infra.jwt.JwtUtils;
import com.landy.core.fixture.FirebaseTestConfiguration;
import com.landy.core.fixture.MaintenanceEntityFixtures;
import com.landy.core.maintenance.domain.entity.MaintenanceVendor;
import com.landy.core.maintenance.domain.type.MaintenanceCategory;
import com.landy.core.maintenance.implementation.MaintenanceUserDataLifecycle;
import com.landy.core.maintenance.infra.persistence.MaintenanceVendorRepository;
import com.landy.core.user.domain.entity.User;
import com.landy.core.user.domain.type.OAuthProvider;
import com.landy.core.user.domain.type.UserStatus;
import com.landy.core.user.infra.persistence.UserRepository;
import com.landy.usecases.maintenance.application.MaintenanceRequestUseCase;
import com.landy.usecases.maintenance.application.dto.MaintenanceComparisonResponse;
import com.landy.usecases.maintenance.application.dto.MaintenanceDraftCommand;
import com.landy.usecases.maintenance.application.dto.MaintenanceQuoteDetail;
import com.landy.usecases.maintenance.application.dto.MaintenanceRequestDetail;
import com.landy.usecases.maintenance.application.type.ExternalMaintenanceCategory;
import com.landy.usecases.maintenance.application.type.ExternalMaintenanceTiming;

/**
 * 관리자 정정을 사용자 경로의 공개 결과가 비공개 정보 없이 읽고, 사용자 경로의 탈퇴 정리가 남긴 삭제 표시를 관리자 이력 조회가
 * 따르는지 함께 검증한다. 사용자 HTTP 계약은 API 테스트가 소유한다.
 */
// 다른 create-drop 컨텍스트의 종료가 이 테스트의 테이블을 제거하지 않도록 DB 이름을 분리한다.
@SpringBootTest(
        classes = AdminCoreContractApplication.class,
        properties =
                "spring.datasource.url=jdbc:h2:mem:maintenance-quote-correction-http;MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DEFAULT_NULL_ORDERING=HIGH;NON_KEYWORDS=VALUE")
@Import(FirebaseTestConfiguration.class)
@Transactional
class AdminMaintenanceQuoteCorrectionControllerIntegrationTest {

    @Autowired
    WebApplicationContext webApplicationContext;

    @Autowired
    UserRepository userRepository;

    @Autowired
    MaintenanceVendorRepository maintenanceVendorRepository;

    @Autowired
    JwtUtils jwtUtils;

    @Autowired
    ObjectMapper objectMapper;

    // 관리자 처리 시각과 같은 기준으로 기대값을 만든다.
    @Autowired
    @Qualifier(AdminClockConfig.ADMIN_CLOCK) Clock clock;

    @Autowired
    MaintenanceUserDataLifecycle maintenanceUserDataLifecycle;

    @Autowired
    JdbcTemplate jdbcTemplate;

    @Autowired
    MaintenanceRequestUseCase maintenanceRequestUseCase;

    @Autowired
    EntityManager entityManager;

    MockMvc mockMvc;
    String ownerBearer, adminBearer;
    Long ownerId;
    Long requestId, quoteId;
    String respondedAt;

    @BeforeEach
    void setup() throws Exception {
        // 관리자 운영 매핑과 core 매핑이 같은 행을 다루므로 요청마다 운영처럼 새 영속성 컨텍스트를 쓴다.
        mockMvc = MockMvcBuilders.webAppContextSetup(webApplicationContext)
                .addFilter(new PerRequestPersistenceContextFilter(entityManager))
                .build();
        ownerBearer = token(false);
        adminBearer = token(true);
        MaintenanceVendor vendor =
                MaintenanceEntityFixtures.activeVendor("정정 업체", List.of(MaintenanceCategory.CLEANING));
        MaintenanceVendor savedVendor = maintenanceVendorRepository.save(vendor);
        jdbcTemplate.update(
                "update maintenance_vendors set phone=? where vendor_id=?", "010-PRIVATE", savedVendor.getVendorId());
        MaintenanceDraftCommand draftCommand = new MaintenanceDraftCommand(
                null,
                "서울 상세주소",
                null,
                null,
                null,
                ExternalMaintenanceCategory.CLEANING,
                "주방과 욕실 전체 청소가 필요합니다",
                ExternalMaintenanceTiming.ASAP,
                List.of(savedVendor.getVendorId()));
        requestId = maintenanceRequestUseCase.create(ownerId, draftCommand);
        maintenanceRequestUseCase.submit(ownerId, requestId);
        MaintenanceRequestDetail submittedRequest = maintenanceRequestUseCase.detail(ownerId, requestId);
        quoteId = submittedRequest.quotes().getFirst().quoteId();
        respondedAt = LocalDateTime.now(clock).truncatedTo(ChronoUnit.MICROS).toString();
        mockMvc.perform(put("/v1/admin/maintenance-quotes/" + quoteId + "/delivery")
                        .header("Authorization", adminBearer)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"sentAt\":\"" + respondedAt + "\",\"deliveryChannel\":\"PHONE\"}"))
                .andExpect(status().isOk());
        mockMvc.perform(put("/v1/admin/maintenance-quotes/" + quoteId + "/response")
                        .header("Authorization", adminBearer)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(response(100, 200)))
                .andExpect(status().isOk());
    }

    String token(boolean isAdmin) {
        User user = User.builder()
                .email(UUID.randomUUID() + "@correction.test")
                .provider(OAuthProvider.GOOGLE)
                .userStatus(UserStatus.VERIFIED)
                .build();
        userRepository.save(user);
        if (isAdmin) grantAdmin(user.getUserId());
        if (!isAdmin) ownerId = user.getUserId();
        return "Bearer " + jwtUtils.getAccessToken(JwtPayload.of(user.getUserId()));
    }

    String path() {
        return "/v1/admin/maintenance-quotes/" + quoteId + "/corrections";
    }

    String response(long min, long max) {
        return """
                {"status":"RECEIVED","quoteType":"RANGE","respondedAt":"%s","minAmount":%d,"maxAmount":%d,"travelFeeIncluded":true,"materialsFeeIncluded":true,"availableDates":[],"conditions":"공개 조건","operatorNote":"PRIVATE_NOTE"}
                """.formatted(respondedAt, min, max);
    }

    String correction(int revision, String reason, long min, long max) {
        return "{\"expectedRevision\":" + revision + ",\"reason\":\"" + reason + "\",\"response\":" + response(min, max)
                + "}";
    }

    @Test
    void publishesCorrectedTotalsImmediatelyButKeepsReasonsActorsAndSnapshotsAdminOnly() throws Exception {
        String reason = "PRIVATE_CORRECTION_REASON";
        mockMvc.perform(post(path())
                        .header("Authorization", adminBearer)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(correction(0, reason, 300, 400)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.quotes[0].quote.minAmount").value(300))
                .andExpect(jsonPath("$.quotes[0].quote.maxAmount").value(400))
                .andExpect(jsonPath("$.quotes[0].quote.revision").value(1))
                .andExpect(jsonPath("$.quotes[0].quote.correctedAt").exists());
        MaintenanceRequestDetail detail = maintenanceRequestUseCase.detail(ownerId, requestId);
        MaintenanceComparisonResponse comparison = maintenanceRequestUseCase.comparison(ownerId, requestId);
        for (MaintenanceQuoteDetail quote :
                List.of(detail.quotes().getFirst(), comparison.quotes().getFirst())) {
            assertThat(quote.totalMinAmount()).isEqualTo(300);
            assertThat(quote.totalMaxAmount()).isEqualTo(400);
            assertThat(quote.revision()).isEqualTo(1);
            assertThat(quote.correctedAt()).isNotNull();
        }
        for (Object publicResult : List.of(detail, comparison)) {
            String serializedPublicResult = objectMapper.writeValueAsString(publicResult);
            assertThat(serializedPublicResult)
                    .doesNotContain(
                            reason,
                            "PRIVATE_NOTE",
                            "010-PRIVATE",
                            "correctedByUserId",
                            "operatorNote",
                            "correctionId",
                            "beforeResponse",
                            "afterResponse");
        }
        mockMvc.perform(get(path()).header("Authorization", adminBearer))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].reason").value(reason))
                .andExpect(jsonPath("$.items[0].before.minAmount").value(100))
                .andExpect(jsonPath("$.items[0].after.minAmount").value(300))
                .andExpect(jsonPath("$.items[0].after.operatorNote").value("PRIVATE_NOTE"))
                .andExpect(jsonPath("$.items[0].correctedByUserId").exists())
                .andExpect(jsonPath("$.items[0].correctedAt").exists())
                .andExpect(jsonPath("$.hasNext").value(false));
    }

    @Test
    void correctionHistoryIsNewestFirstAndRetryDoesNotAddASecondEntry() throws Exception {
        String first = correction(0, "첫 정정", 300, 400);
        for (int i = 0; i < 2; i++) {
            mockMvc.perform(post(path())
                            .header("Authorization", adminBearer)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(first))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.quotes[0].quote.revision").value(1));
        }
        mockMvc.perform(post(path())
                        .header("Authorization", adminBearer)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(correction(1, "두 번째 정정", 500, 600)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.quotes[0].quote.revision").value(2));
        mockMvc.perform(get(path())
                        .header("Authorization", adminBearer)
                        .param("page", "1")
                        .param("size", "1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(1))
                .andExpect(jsonPath("$.items[0].revision").value(2))
                .andExpect(jsonPath("$.items[0].before.minAmount").value(300))
                .andExpect(jsonPath("$.page").value(1))
                .andExpect(jsonPath("$.size").value(1))
                .andExpect(jsonPath("$.hasNext").value(true));
        mockMvc.perform(get(path())
                        .header("Authorization", adminBearer)
                        .param("page", "2")
                        .param("size", "1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].revision").value(1))
                .andExpect(jsonPath("$.hasNext").value(false));
        mockMvc.perform(post(path())
                        .header("Authorization", adminBearer)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(first))
                .andExpect(status().isConflict());
        mockMvc.perform(post(path())
                        .header("Authorization", adminBearer)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(correction(2, "변경 없음", 500, 600)))
                .andExpect(status().isConflict());
        mockMvc.perform(put("/v1/admin/maintenance-quotes/" + quoteId + "/response")
                        .header("Authorization", adminBearer)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(response(700, 800)))
                .andExpect(status().isConflict());
    }

    @Test
    void accountDeletionSoftDeletesCorrectionsAndHidesHistory() throws Exception {
        mockMvc.perform(post(path())
                        .header("Authorization", adminBearer)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(correction(0, "입력 오류", 300, 400)))
                .andExpect(status().isOk());
        maintenanceUserDataLifecycle.deleteForUser(ownerId);
        assertThat(jdbcTemplate.queryForObject(
                        "select count(*) from maintenance_quote_corrections where quote_id=? and deleted_at is null",
                        Integer.class,
                        quoteId))
                .isZero();
        assertThat(jdbcTemplate.queryForObject(
                        "select count(*) from maintenance_quote_corrections where quote_id=?", Integer.class, quoteId))
                .isEqualTo(1);
        mockMvc.perform(get(path()).header("Authorization", adminBearer)).andExpect(status().isNotFound());
        mockMvc.perform(post(path())
                        .header("Authorization", adminBearer)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(correction(1, "입력 오류", 500, 600)))
                .andExpect(status().isNotFound());
    }

    /** 관리자 역할 저장 값만 바꾼다. 역할 변경 동작은 관리자 회원 영역이 검증한다. */
    private void grantAdmin(Long userId) {
        jdbcTemplate.update("update users set role = 'ADMIN' where user_id = ?", userId);
    }
}
