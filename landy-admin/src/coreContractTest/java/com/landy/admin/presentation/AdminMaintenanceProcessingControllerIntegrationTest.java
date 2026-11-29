package com.landy.admin.presentation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Clock;
import java.time.LocalDateTime;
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
import com.landy.core.maintenance.infra.persistence.MaintenanceVendorRepository;
import com.landy.core.user.domain.entity.User;
import com.landy.core.user.domain.type.OAuthProvider;
import com.landy.core.user.domain.type.UserStatus;
import com.landy.core.user.infra.persistence.UserRepository;
import com.landy.usecases.global.exception.BusinessException;
import com.landy.usecases.global.exception.ErrorCode;
import com.landy.usecases.maintenance.application.MaintenanceRequestUseCase;
import com.landy.usecases.maintenance.application.dto.MaintenanceComparisonResponse;
import com.landy.usecases.maintenance.application.dto.MaintenanceDraftCommand;
import com.landy.usecases.maintenance.application.dto.MaintenanceRequestDetail;
import com.landy.usecases.maintenance.application.dto.MaintenanceRequestListResponse;
import com.landy.usecases.maintenance.application.type.ExternalMaintenanceCategory;
import com.landy.usecases.maintenance.application.type.ExternalMaintenanceTiming;

/**
 * 관리자 HTTP로 기록한 처리 상태를 사용자 경로의 상세·비교·목록이 운영자 정보 없이 읽는지 검증한다. 사용자 요청 준비와 후속 공개
 * 값 조회는 실제 core 유스케이스로 수행한다.
 */
@SpringBootTest(classes = AdminCoreContractApplication.class)
@Import(FirebaseTestConfiguration.class)
@Transactional
class AdminMaintenanceProcessingControllerIntegrationTest {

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
    MaintenanceRequestUseCase maintenanceRequestUseCase;

    @Autowired
    EntityManager entityManager;

    @Autowired
    JdbcTemplate jdbcTemplate;

    MockMvc mockMvc;
    String adminBearer;
    Long ownerId, otherUserId;
    Long requestId, quoteId;

    @BeforeEach
    void setup() throws Exception {
        // 관리자 운영 매핑과 core 매핑이 같은 행을 다루므로 요청마다 운영처럼 새 영속성 컨텍스트를 쓴다.
        mockMvc = MockMvcBuilders.webAppContextSetup(webApplicationContext)
                .addFilter(new PerRequestPersistenceContextFilter(entityManager))
                .build();
        User ownerUser = createUser(false);
        User adminUser = createUser(true);
        User otherUser = createUser(false);
        ownerId = ownerUser.getUserId();
        otherUserId = otherUser.getUserId();
        adminBearer = bearerFor(adminUser);
        MaintenanceVendor vendor =
                MaintenanceEntityFixtures.activeVendor("처리 상태 업체", List.of(MaintenanceCategory.CLEANING));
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
    }

    User createUser(boolean isAdmin) {
        User user = User.builder()
                .email(UUID.randomUUID() + "@processing.test")
                .provider(OAuthProvider.GOOGLE)
                .userStatus(UserStatus.VERIFIED)
                .build();
        User saved = userRepository.save(user);
        if (isAdmin) grantAdmin(saved.getUserId());
        return saved;
    }

    String bearerFor(User user) {
        return "Bearer " + jwtUtils.getAccessToken(JwtPayload.of(user.getUserId()));
    }

    String requestPath() {
        return "/v1/admin/maintenance-requests/" + requestId + "/processing";
    }

    String quotePath() {
        return "/v1/admin/maintenance-quotes/" + quoteId + "/processing";
    }

    @Test
    void requestAndVendorProcessingArePublicWithoutOperatorIdentityAndCanFilterAdminLists() throws Exception {
        String deadline = LocalDateTime.now(clock).plusDays(4).withNano(0).toString();
        mockMvc.perform(patch(requestPath())
                        .header("Authorization", adminBearer)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"status\":\"DELAYED\",\"reason\":\"현장 정보 확인\",\"closesAt\":\"" + deadline + "\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.request.processingStatus").value("DELAYED"))
                .andExpect(jsonPath("$.request.processingReason").value("현장 정보 확인"));
        mockMvc.perform(patch(quotePath())
                        .header("Authorization", adminBearer)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"status\":\"DELAYED\",\"reason\":\"업체 일정 확인\",\"closesAt\":\"" + deadline + "\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.quotes[0].quote.processingStatus").value("DELAYED"))
                .andExpect(jsonPath("$.counts.delayedCount").value(1));
        MaintenanceRequestDetail publicDetail = maintenanceRequestUseCase.detail(ownerId, requestId);
        assertThat(publicDetail.request().processingUpdatedAt()).isNotNull();
        assertThat(publicDetail.quotes().getFirst().processingReason()).isEqualTo("업체 일정 확인");
        String serializedPublicDetail = objectMapper.writeValueAsString(publicDetail);
        assertThat(serializedPublicDetail)
                .doesNotContain("processingUpdatedByUserId", "operatorNote", "vendorPhone", "010-PRIVATE");
        MaintenanceComparisonResponse comparison = maintenanceRequestUseCase.comparison(ownerId, requestId);
        assertThat(comparison.processingStatus().name()).isEqualTo("DELAYED");
        MaintenanceRequestListResponse requestList = maintenanceRequestUseCase.list(ownerId, 1, 20);
        assertThat(requestList.items().getFirst().processingStatus().name()).isEqualTo("DELAYED");
        String filtered = mockMvc.perform(get("/v1/admin/maintenance-requests")
                        .header("Authorization", adminBearer)
                        .param("processingStatus", "DELAYED")
                        .param("vendorProcessingStatus", "DELAYED"))
                .andExpect(status().isOk())
                .andReturn()
                .getResponse()
                .getContentAsString();
        assertThat(objectMapper.readTree(filtered).path("requests").findValues("requestId").stream()
                        .map(n -> n.asLong()))
                .contains(requestId);
        mockMvc.perform(patch(quotePath())
                        .header("Authorization", adminBearer)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"status\":\"REJECTED\",\"reason\":\"업체 작업 범위 외\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.counts.rejectedCount").value(1))
                .andExpect(jsonPath("$.counts.declinedCount").value(0));
        String noLongerDelayed = mockMvc.perform(get("/v1/admin/maintenance-requests")
                        .header("Authorization", adminBearer)
                        .param("vendorProcessingStatus", "DELAYED"))
                .andExpect(status().isOk())
                .andReturn()
                .getResponse()
                .getContentAsString();
        assertThat(objectMapper.readTree(noLongerDelayed).path("requests").findValues("requestId").stream()
                        .map(n -> n.asLong()))
                .doesNotContain(requestId);
        String rejected = mockMvc.perform(get("/v1/admin/maintenance-requests")
                        .header("Authorization", adminBearer)
                        .param("vendorProcessingStatus", "REJECTED"))
                .andExpect(status().isOk())
                .andReturn()
                .getResponse()
                .getContentAsString();
        assertThat(objectMapper.readTree(rejected).path("requests").findValues("requestId").stream()
                        .map(n -> n.asLong()))
                .contains(requestId);
        assertThatThrownBy(() -> maintenanceRequestUseCase.detail(otherUserId, requestId))
                .isInstanceOfSatisfying(
                        BusinessException.class,
                        exception -> assertThat(exception.getErrorCode()).isEqualTo(ErrorCode.MAINTENANCE_FORBIDDEN));
    }

    @Test
    void requestRejectionPublishesRequiredReasonAndPreservesIndividualRejection() throws Exception {
        mockMvc.perform(patch(quotePath())
                        .header("Authorization", adminBearer)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"status\":\"REJECTED\",\"reason\":\"업체 개별 사유\"}"))
                .andExpect(status().isOk());
        mockMvc.perform(patch(requestPath())
                        .header("Authorization", adminBearer)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"status\":\"REJECTED\",\"reason\":\"요청 전체 사유\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.request.status").value("CLOSED"))
                .andExpect(jsonPath("$.request.closeReason").value("REJECTED"));
        MaintenanceRequestDetail rejectedRequest = maintenanceRequestUseCase.detail(ownerId, requestId);
        assertThat(rejectedRequest.request().processingReason()).isEqualTo("요청 전체 사유");
        assertThat(rejectedRequest.quotes().getFirst().processingReason()).isEqualTo("업체 개별 사유");
        String filtered = mockMvc.perform(get("/v1/admin/maintenance-requests")
                        .header("Authorization", adminBearer)
                        .param("status", "CLOSED")
                        .param("processingStatus", "REJECTED"))
                .andExpect(status().isOk())
                .andReturn()
                .getResponse()
                .getContentAsString();
        assertThat(objectMapper.readTree(filtered).path("requests").findValues("requestId").stream()
                        .map(n -> n.asLong()))
                .contains(requestId);
    }

    /** 관리자 역할 저장 값만 바꾼다. 역할 변경 동작은 관리자 회원 영역이 검증한다. */
    private void grantAdmin(Long userId) {
        jdbcTemplate.update("update users set role = 'ADMIN' where user_id = ?", userId);
    }
}
