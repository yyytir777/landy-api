package com.landy.admin.presentation;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.LocalDate;
import java.time.LocalDateTime;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.context.WebApplicationContext;

import com.landy.admin.AdminApplication;
import com.landy.admin.fixture.AdminFirebaseTestConfiguration;
import com.landy.admin.fixture.AdminRentalFixture;
import com.landy.admin.global.auth.AdminJwtCodec;

/** 관리자 납부 조회 HTTP 계약을 확인한다. 납부 행은 사용자 경로와 같은 모양으로 SQL로 준비한다. */
@SpringBootTest(classes = AdminApplication.class)
@Import(AdminFirebaseTestConfiguration.class)
@Transactional
class AdminPaymentControllerTest {

    @Autowired
    private WebApplicationContext context;

    @Autowired
    private JdbcClient jdbcClient;

    @Autowired
    private AdminJwtCodec adminJwtCodec;

    private AdminRentalFixture fixture;
    private MockMvc mockMvc;
    private String adminBearer;
    private String userBearer;
    private Long normalUserId;
    private Long paymentId;
    private long tenantA;
    private long tenantB;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.webAppContextSetup(context).build();
        fixture = new AdminRentalFixture(jdbcClient);
        // 다른 테스트의 납부와 섞이지 않도록 큰 임차인 ID를 쓴다(논리 FK).
        tenantA = 9_100_000_000L + System.nanoTime() % 1_000_000;
        tenantB = tenantA + 1;

        long admin = fixture.admin();
        adminBearer = "Bearer " + adminJwtCodec.issue(admin).accessToken();

        normalUserId = fixture.user();
        userBearer = "Bearer " + adminJwtCodec.issue(normalUserId).accessToken();

        paymentId = fixture.payment(
                admin, tenantA, LocalDate.of(2025, 1, 1), LocalDate.of(2025, 1, 10), 500_000L, "MANUAL", null);
        fixture.payment(
                normalUserId,
                tenantB,
                LocalDate.of(2025, 2, 1),
                LocalDate.of(2025, 2, 10),
                600_000L,
                "BANK_AUTO",
                null);
    }

    @Test
    void 어드민이_납부내역_목록을_조회한다() throws Exception {
        mockMvc.perform(get("/v1/admin/payments").header(HttpHeaders.AUTHORIZATION, adminBearer))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.payments").isArray())
                .andExpect(jsonPath("$.payments.length()").value(org.hamcrest.Matchers.greaterThanOrEqualTo(1)))
                .andExpect(jsonPath("$.page").value(0))
                .andExpect(jsonPath("$.size").value(20));
    }

    @Test
    void 어드민이_납부내역_상세를_조회한다() throws Exception {
        mockMvc.perform(get("/v1/admin/payments/" + paymentId).header(HttpHeaders.AUTHORIZATION, adminBearer))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.paymentId").value(paymentId))
                .andExpect(jsonPath("$.tenantId").value(tenantA))
                .andExpect(jsonPath("$.billingMonth").value("2025-01-01"))
                .andExpect(jsonPath("$.paidAt").value("2025-01-10"))
                .andExpect(jsonPath("$.amount").value(500000))
                .andExpect(jsonPath("$.paymentSource").value("MANUAL"))
                .andExpect(jsonPath("$.updatedAt").value("2026-01-01T09:00:00"))
                .andExpect(jsonPath("$.rentAmount").doesNotExist())
                .andExpect(jsonPath("$.maintenanceAmount").doesNotExist());
    }

    @Test
    void 어드민이_납부내역을_유저ID로_필터링한다() throws Exception {
        mockMvc.perform(get("/v1/admin/payments")
                        .param("userId", String.valueOf(normalUserId))
                        .header(HttpHeaders.AUTHORIZATION, adminBearer))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.payments.length()").value(1))
                .andExpect(jsonPath("$.payments[0].userId").value(normalUserId));
    }

    @Test
    void 어드민이_납부내역을_임차인ID와_출처로_필터링한다() throws Exception {
        mockMvc.perform(get("/v1/admin/payments")
                        .param("tenantId", String.valueOf(tenantB))
                        .header(HttpHeaders.AUTHORIZATION, adminBearer))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.payments.length()").value(1))
                .andExpect(jsonPath("$.payments[0].tenantId").value(tenantB));

        mockMvc.perform(get("/v1/admin/payments")
                        .param("tenantId", String.valueOf(tenantB))
                        .param("source", "MANUAL")
                        .header(HttpHeaders.AUTHORIZATION, adminBearer))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.payments.length()").value(0));
    }

    @Test
    void 잘못된_출처와_역전된_청구월_범위는_거절한다() throws Exception {
        mockMvc.perform(get("/v1/admin/payments")
                        .param("source", "CASH")
                        .header(HttpHeaders.AUTHORIZATION, adminBearer))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.type").value("/problems/query-param-invalid"));
        mockMvc.perform(get("/v1/admin/payments")
                        .param("from", "2025-02-01")
                        .param("to", "2025-01-01")
                        .header(HttpHeaders.AUTHORIZATION, adminBearer))
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.type").value("/problems/payment-date-range-invalid"));
    }

    @Test
    void duplicateHistoryReturnsActivePaymentIdsWithoutDeletedRows() throws Exception {
        // H2 entity 스키마에는 운영의 중복 방지 인덱스가 없다. 과거 중복 데이터의 조회 결과를 확인한다.
        long duplicate = fixture.payment(
                normalUserId, tenantB, LocalDate.of(2025, 2, 1), LocalDate.of(2025, 2, 15), 600_000L, "MANUAL", null);
        fixture.payment(
                normalUserId,
                tenantB,
                LocalDate.of(2025, 2, 1),
                LocalDate.of(2025, 2, 16),
                600_000L,
                "MANUAL",
                LocalDateTime.of(2025, 3, 1, 0, 0));

        mockMvc.perform(get("/v1/admin/payments/duplicates")
                        .param("tenantId", String.valueOf(tenantB))
                        .header(HttpHeaders.AUTHORIZATION, adminBearer))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.groups.length()").value(1))
                .andExpect(jsonPath("$.groups[0].tenantId").value(tenantB))
                .andExpect(jsonPath("$.groups[0].billingMonth").value("2025-02-01"))
                .andExpect(jsonPath("$.groups[0].count").value(2))
                .andExpect(jsonPath("$.groups[0].paymentIds.length()").value(2))
                .andExpect(jsonPath("$.groups[0].paymentIds").value(org.hamcrest.Matchers.hasItem((int) duplicate)))
                .andExpect(jsonPath("$.page").value(0))
                .andExpect(jsonPath("$.size").value(20))
                .andExpect(jsonPath("$.totalElements").value(1));
    }

    @Test
    void 존재하지_않는_납부내역_조회시_404를_반환한다() throws Exception {
        mockMvc.perform(get("/v1/admin/payments/999999999").header(HttpHeaders.AUTHORIZATION, adminBearer))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.type").value("/problems/payment-not-found"));
    }
}
