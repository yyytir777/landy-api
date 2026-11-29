package com.landy.admin.presentation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.UUID;

import jakarta.persistence.EntityManager;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.event.RecordApplicationEvents;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.context.WebApplicationContext;

import com.landy.admin.AdminApplication;
import com.landy.admin.fixture.AdminAccountFixture;
import com.landy.admin.fixture.AdminFirebaseTestConfiguration;
import com.landy.admin.fixture.AdminUserRows;
import com.landy.admin.global.auth.AdminJwtCodec;
import com.landy.admin.infra.fcm.AdminFcmClient;
import com.landy.admin.infra.persistence.AdminRefreshTokenRepository;
import com.landy.admin.infra.persistence.AdminUserAccountRepository;
import com.landy.admin.infra.subscription.AdminSubscriptionAccessProperties;

/** 기존 관리자 사용자 컨텍스트 준비를 그대로 재사용하며 실제 인증·DTO·DB 저장·멱등 계약을 검증한다. */
@SpringBootTest(classes = AdminApplication.class)
@Import(AdminFirebaseTestConfiguration.class)
@RecordApplicationEvents
@Transactional
class AdminSubscriptionControllerTest {
    @Autowired
    private WebApplicationContext context;

    @Autowired
    private AdminUserAccountRepository adminUserAccountRepository;

    @Autowired
    private AdminJwtCodec adminJwtCodec;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private EntityManager entityManager;

    @Autowired
    private AdminSubscriptionAccessProperties accessProperties;

    @MockitoBean
    private AdminRefreshTokenRepository refreshTokenRepository;

    @MockitoBean
    private AdminFcmClient adminFcmClient;

    private MockMvc mvc;
    private long adminId;
    private long userId;
    private String bearer;

    @BeforeEach
    void setUp() {
        mvc = MockMvcBuilders.webAppContextSetup(context).build();
        adminId = AdminUserRows.insertUser(jdbcTemplate, "GOOGLE", "VERIFIED");
        userId = AdminUserRows.insertUser(jdbcTemplate, "KAKAO", "VERIFIED");
        AdminAccountFixture.grantAdmin(adminUserAccountRepository, adminId);
        bearer = "Bearer " + adminJwtCodec.issue(adminId).accessToken();
    }

    @Test
    void grantIsAuthenticatedAuditedIdempotentAndPayloadChangesConflict() throws Exception {
        String path = path() + "/grants";
        String payload = "{\"permanent\":true,\"reason\":\"운영 지원\"}";
        mvc.perform(post(path).contentType(MediaType.APPLICATION_JSON).content(payload))
                .andExpect(status().isUnauthorized());
        mvc.perform(post(path)
                        .header(
                                "Authorization",
                                "Bearer " + adminJwtCodec.issue(userId).accessToken())
                        .header("Idempotency-Key", "k")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(payload))
                .andExpect(status().isForbidden());
        mvc.perform(post(path)
                        .header("Authorization", bearer)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(payload))
                .andExpect(status().isBadRequest());
        mvc.perform(post(path)
                        .header("Authorization", bearer)
                        .header("Idempotency-Key", "k")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(payload))
                .andExpect(status().isOk())
                .andExpect(jsonPath("createdByAdminId").value(adminId))
                .andExpect(jsonPath("permanent").value(true))
                .andExpect(jsonPath("active").value(true));
        entityManager.flush();
        entityManager.clear();
        mvc.perform(post(path)
                        .header("Authorization", bearer)
                        .header("Idempotency-Key", "k")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(payload))
                .andExpect(status().isOk());
        mvc.perform(post(path)
                        .header("Authorization", bearer)
                        .header("Idempotency-Key", "k")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"permanent\":true,\"reason\":\"다른 사유\"}"))
                .andExpect(status().isConflict());
        assertThat(jdbcTemplate.queryForObject(
                        "SELECT count(*) FROM subscription_grants WHERE user_id = ?", Integer.class, userId))
                .isEqualTo(1);
    }

    @Test
    void serverPermanentGrantDoesNotHidePaidRenewalAndSelectedRevocationLeavesStoreAccess() throws Exception {
        insertStore("PRODUCTION", Instant.now().plusSeconds(3600));
        mvc.perform(post(path() + "/grants")
                        .header("Authorization", bearer)
                        .header("Idempotency-Key", "k")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"permanent\":true,\"reason\":\"지원\"}"))
                .andExpect(status().isOk());
        mvc.perform(get(path()).header("Authorization", bearer))
                .andExpect(status().isOk())
                .andExpect(jsonPath("effectiveAccess.tier").value("PRO"))
                .andExpect(jsonPath("effectiveAccess.permanent").value(true))
                .andExpect(jsonPath("storeSubscriptions[0].autoRenewalStatus").value("WILL_RENEW"));
        Long grantId = jdbcTemplate.queryForObject(
                "SELECT subscription_grant_id FROM subscription_grants WHERE user_id = ?", Long.class, userId);
        mvc.perform(post(path() + "/grants/" + grantId + "/revoke")
                        .header("Authorization", bearer)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reason\":\"선택 회수\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("revokedByAdminId").value(adminId));
        mvc.perform(get(path()).header("Authorization", bearer))
                .andExpect(status().isOk())
                .andExpect(jsonPath("effectiveAccess.tier").value("PRO"))
                .andExpect(jsonPath("effectiveAccess.permanent").value(false))
                .andExpect(jsonPath("effectiveAccess.sources[0]").value("REVENUECAT"));
    }

    @Test
    void directDatabaseGrantIsVisibleWithoutRevenueCatAndExpiryIsExclusive() throws Exception {
        Instant now = Instant.now();
        LocalDateTime audit = AdminUserRows.SEEDED_AT;
        jdbcTemplate.update(
                """
                INSERT INTO subscription_grants (user_id, entitlement_key, starts_at, expires_at, permanent,
                     created_by_kind, created_by_operator, reason, request_key, created_at, updated_at)
                VALUES (?, 'PRO', ?, ?, FALSE, 'DB_OPERATOR', 'operator', '고객 지원', 'db-k', ?, ?)
                """,
                userId,
                now.minusSeconds(60).atOffset(ZoneOffset.UTC),
                now.plusSeconds(3600).atOffset(ZoneOffset.UTC),
                audit,
                audit);
        mvc.perform(get(path()).header("Authorization", bearer))
                .andExpect(status().isOk())
                .andExpect(jsonPath("effectiveAccess.tier").value("PRO"))
                .andExpect(jsonPath("grants[0].createdByOperator").value("operator"));
        jdbcTemplate.update(
                "UPDATE subscription_grants SET expires_at = ? WHERE user_id = ?",
                now.minusSeconds(1).atOffset(ZoneOffset.UTC),
                userId);
        entityManager.clear();
        mvc.perform(get(path()).header("Authorization", bearer))
                .andExpect(status().isOk())
                .andExpect(jsonPath("effectiveAccess.tier").value("FREE"));
    }

    @Test
    void reconcileWritesOnlyOneCoordinatorAndCoalescesProcessingRequests() throws Exception {
        String requestPath = path() + "/reconcile";
        for (int i = 0; i < 2; i++) {
            mvc.perform(post(requestPath)
                            .header("Authorization", bearer)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"environment\":\"PRODUCTION\"}"))
                    .andExpect(status().isAccepted())
                    .andExpect(jsonPath("requestedGeneration").value(1));
        }
        entityManager.flush();
        jdbcTemplate.update(
                """
                UPDATE subscription_sync_requests SET state = 'PROCESSING', claimed_generation = requested_generation,
                    claim_token = ?, lease_until = ? WHERE user_id = ?
                """, UUID.randomUUID(), Instant.now().plusSeconds(120).atOffset(ZoneOffset.UTC), userId);
        entityManager.clear();
        for (int i = 0; i < 2; i++) {
            mvc.perform(post(requestPath)
                            .header("Authorization", bearer)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"environment\":\"PRODUCTION\"}"))
                    .andExpect(status().isAccepted())
                    .andExpect(jsonPath("state").value("PROCESSING"))
                    .andExpect(jsonPath("requestedGeneration").value(2));
        }
        entityManager.flush();
        assertThat(jdbcTemplate.queryForObject(
                        "SELECT count(*) FROM subscription_sync_requests WHERE user_id = ?", Integer.class, userId))
                .isEqualTo(1);
        boolean previousEnabled = accessProperties.isEnabled();
        accessProperties.setEnabled(true);
        try {
            mvc.perform(get(path()).header("Authorization", bearer))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("effectiveAccess.tier").value("UNKNOWN"));
        } finally {
            accessProperties.setEnabled(previousEnabled);
        }
    }

    @Test
    void sandboxCannotGrantProductionAccountAccessAndDeletedUserCannotReceiveGrant() throws Exception {
        insertStore("SANDBOX", Instant.now().plusSeconds(3600));
        mvc.perform(get(path()).header("Authorization", bearer))
                .andExpect(status().isOk())
                .andExpect(jsonPath("effectiveAccess.tier").value("FREE"));
        mvc.perform(post(path() + "/reconcile")
                        .header("Authorization", bearer)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"environment\":\"SANDBOX\"}"))
                .andExpect(status().isUnprocessableEntity());
        jdbcTemplate.update("UPDATE users SET deleted_at = ? WHERE user_id = ?", AdminUserRows.SEEDED_AT, userId);
        entityManager.clear();
        mvc.perform(post(path() + "/grants")
                        .header("Authorization", bearer)
                        .header("Idempotency-Key", "k")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"permanent\":true,\"reason\":\"지원\"}"))
                .andExpect(status().isNotFound());
    }

    private String path() {
        return "/v1/admin/users/" + userId + "/subscription";
    }

    private void insertStore(String environment, Instant until) {
        jdbcTemplate.update(
                """
                INSERT INTO store_subscriptions (user_id, environment, revenuecat_subscription_id, product_id,
                    product_identifier, plan, store, status, gives_access, auto_renewal_status, current_period_end,
                    access_end, fetched_at, applied_generation, created_at, updated_at)
                VALUES (?, ?, ?, 'rc-product', 'landy_pro:monthly', 'MONTHLY', 'PLAY_STORE', 'ACTIVE', TRUE,
                    'WILL_RENEW', ?, ?, ?, 1, ?, ?)
                """,
                userId,
                environment,
                UUID.randomUUID().toString(),
                until.atOffset(ZoneOffset.UTC),
                until.atOffset(ZoneOffset.UTC),
                Instant.now().atOffset(ZoneOffset.UTC),
                AdminUserRows.SEEDED_AT,
                AdminUserRows.SEEDED_AT);
    }
}
