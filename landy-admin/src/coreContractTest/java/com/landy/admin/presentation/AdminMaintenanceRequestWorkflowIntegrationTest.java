package com.landy.admin.presentation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.List;
import java.util.UUID;

import jakarta.persistence.EntityManager;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.context.WebApplicationContext;

import tools.jackson.databind.ObjectMapper;

import com.landy.admin.AdminCoreContractApplication;
import com.landy.admin.fixture.PerRequestPersistenceContextFilter;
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
import com.landy.usecases.maintenance.application.type.ExternalMaintenanceCategory;
import com.landy.usecases.maintenance.application.type.ExternalMaintenanceTiming;

/**
 * 실제 사용자 경로에서 제출한 요청을 관리자 HTTP가 조회·처리할 수 있고, 운영자 기록을 사용자 경로가 비공개 정보 없이 읽는지
 * 확인한다.
 */
@SpringBootTest(classes = AdminCoreContractApplication.class)
@Import(FirebaseTestConfiguration.class)
@Transactional
class AdminMaintenanceRequestWorkflowIntegrationTest {

    @Autowired
    private WebApplicationContext webApplicationContext;

    @Autowired
    private MaintenanceRequestUseCase maintenanceRequestUseCase;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private MaintenanceVendorRepository maintenanceVendorRepository;

    @Autowired
    private JwtUtils jwtUtils;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private EntityManager entityManager;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    private MockMvc mockMvc;
    private Long ownerId;
    private Long otherUserId;
    private Long vendorId;
    private String adminBearer;

    @BeforeEach
    void setUp() {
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
        MaintenanceVendor vendor = MaintenanceEntityFixtures.activeVendor(
                "청소업체", "서울", null, null, List.of(MaintenanceCategory.CLEANING), null);
        MaintenanceVendor savedVendor = maintenanceVendorRepository.save(vendor);
        vendorId = savedVendor.getVendorId();
        // 업체 연락처는 운영자가 원장에 적재하며 공개 매핑에는 없다.
        jdbcTemplate.update("update maintenance_vendors set phone=? where vendor_id=?", "010-SECRET", vendorId);
    }

    @Test
    void draftRequestsAreNotExposedToAdministrators() throws Exception {
        MaintenanceDraftCommand emptyDraft =
                new MaintenanceDraftCommand(null, null, null, null, null, null, null, null, List.of());
        Long draftRequestId = maintenanceRequestUseCase.create(ownerId, emptyDraft);
        MaintenanceRequestDetail draftDetail = maintenanceRequestUseCase.detail(ownerId, draftRequestId);
        assertThat(draftDetail.request().status().name()).isEqualTo("DRAFT");

        mockMvc.perform(get("/v1/admin/maintenance-requests/{requestId}", draftRequestId)
                        .header(HttpHeaders.AUTHORIZATION, adminBearer))
                .andExpect(status().isNotFound());
    }

    @Test
    void operatorDeliveryAndReplyImmediatelyAppearInPrivateSafeComparison() throws Exception {
        MaintenanceDraftCommand draftCommand = new MaintenanceDraftCommand(
                null,
                "상세주소 비공개",
                null,
                null,
                null,
                ExternalMaintenanceCategory.CLEANING,
                "주방과 욕실 전체 청소가 필요합니다",
                ExternalMaintenanceTiming.ASAP,
                List.of(vendorId));
        Long requestId = maintenanceRequestUseCase.create(ownerId, draftCommand);
        maintenanceRequestUseCase.submit(ownerId, requestId);
        MaintenanceRequestDetail submittedRequest = maintenanceRequestUseCase.detail(ownerId, requestId);
        assertThat(submittedRequest.request().vendorIds()).isEmpty();
        Long quoteId = submittedRequest.quotes().getFirst().quoteId();
        String submittedAt = submittedRequest.request().submittedAt().toString();
        maintenanceRequestUseCase.submit(ownerId, requestId);
        MaintenanceRequestDetail repeatedSubmission = maintenanceRequestUseCase.detail(ownerId, requestId);
        assertThat(repeatedSubmission.quotes()).hasSize(1);
        assertThat(repeatedSubmission.quotes().getFirst().quoteId()).isEqualTo(quoteId);

        String response = """
                {"status":"RECEIVED","quoteType":"RANGE","respondedAt":"%s","minAmount":100000,"maxAmount":150000,"travelFeeIncluded":true,"materialsFeeIncluded":false,"materialsFeeMin":10000,"materialsFeeMax":20000,"operatorNote":"내부 비밀"}
                """.formatted(submittedAt);
        mockMvc.perform(put("/v1/admin/maintenance-quotes/{quoteId}/response", quoteId)
                        .header(HttpHeaders.AUTHORIZATION, adminBearer)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(response))
                .andExpect(status().isConflict());
        mockMvc.perform(put("/v1/admin/maintenance-quotes/{quoteId}/delivery", quoteId)
                        .header(HttpHeaders.AUTHORIZATION, adminBearer)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"sentAt\":\"" + submittedAt + "\",\"deliveryChannel\":\"PHONE\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.quotes[0].vendorPhone").value("010-SECRET"))
                .andExpect(jsonPath("$.deliveryContent.addressSnapshot").doesNotExist());
        mockMvc.perform(put("/v1/admin/maintenance-quotes/{quoteId}/response", quoteId)
                        .header(HttpHeaders.AUTHORIZATION, adminBearer)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(response))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.quotes[0].operatorNote").value("내부 비밀"));

        MaintenanceComparisonResponse comparison = maintenanceRequestUseCase.comparison(ownerId, requestId);
        assertThat(comparison.counts().pricedQuoteCount()).isEqualTo(1);
        assertThat(comparison.quotes().getFirst().totalMinAmount()).isEqualTo(110000);
        String serializedComparison = objectMapper.writeValueAsString(comparison);
        assertThat(serializedComparison)
                .doesNotContain("operatorNote", "recordedByUserId", "sentByUserId", "010-SECRET", "내부 비밀");
        assertThatThrownBy(() -> maintenanceRequestUseCase.quote(otherUserId, quoteId))
                .isInstanceOfSatisfying(
                        BusinessException.class,
                        exception -> assertThat(exception.getErrorCode()).isEqualTo(ErrorCode.MAINTENANCE_FORBIDDEN));
        mockMvc.perform(get("/v1/admin/maintenance-requests")
                        .header(HttpHeaders.AUTHORIZATION, adminBearer)
                        .param("quoteStatus", "RECEIVED"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.page").value(1))
                .andExpect(jsonPath("$.totalElements").value(1));
    }

    private User createUser(boolean admin) {
        User user = User.builder()
                .email(UUID.randomUUID() + "@workflow.test")
                .provider(OAuthProvider.GOOGLE)
                .userStatus(UserStatus.VERIFIED)
                .build();
        User saved = userRepository.save(user);
        if (admin) grantAdmin(saved.getUserId());
        return saved;
    }

    private String bearerFor(User user) {
        return "Bearer " + jwtUtils.getAccessToken(JwtPayload.of(user.getUserId()));
    }

    /** 관리자 역할 저장 값만 바꾼다. 역할 변경 동작은 관리자 회원 영역이 검증한다. */
    private void grantAdmin(Long userId) {
        jdbcTemplate.update("update users set role = 'ADMIN' where user_id = ?", userId);
    }
}
