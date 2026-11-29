package com.landy.admin.presentation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.verify;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import jakarta.persistence.EntityManager;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.context.WebApplicationContext;

import com.landy.admin.AdminApplication;
import com.landy.admin.application.dto.AdminDispatchMessage;
import com.landy.admin.application.dto.AdminPushSendResult;
import com.landy.admin.domain.type.AdminNotificationType;
import com.landy.admin.domain.type.AdminPlatform;
import com.landy.admin.domain.vo.AdminPushMessage;
import com.landy.admin.fixture.AdminAccountFixture;
import com.landy.admin.fixture.AdminFirebaseTestConfiguration;
import com.landy.admin.fixture.AdminNotifyRows;
import com.landy.admin.fixture.AdminUserRows;
import com.landy.admin.global.auth.AdminJwtCodec;
import com.landy.admin.infra.fcm.AdminFcmClient;
import com.landy.admin.infra.persistence.AdminUserAccountRepository;

/**
 * 알림 관리자 API의 HTTP 계약과 관리자 쓰기의 저장 결과를 확인한다. 사용자 경로가 만드는 알림·토큰·outbox 행은 SQL로 직접
 * 만든다. 관리자가 쓴 행을 사용자 경로가 읽고 보내는지는 core 데이터 계약 검증이 맡는다.
 */
@SpringBootTest(classes = AdminApplication.class)
@Import(AdminFirebaseTestConfiguration.class)
@Transactional
class AdminNotificationControllerTest {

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

    @MockitoBean
    private AdminFcmClient adminFcmClient;

    private MockMvc mockMvc;
    private String adminBearer;
    private Long adminId;
    private Long outboxId;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.webAppContextSetup(context).build();

        // 어드민 유저
        adminId = AdminUserRows.insertUser(jdbcTemplate, "GOOGLE", "VERIFIED");
        AdminAccountFixture.grantAdmin(adminUserAccountRepository, adminId);
        adminBearer = "Bearer " + adminJwtCodec.issue(adminId).accessToken();

        // 사용자 경로가 만든 인앱 알림과 발송 예약
        long notificationId = AdminNotifyRows.insertNotification(
                jdbcTemplate,
                adminId,
                1L,
                AdminNotificationType.DUE,
                "월세 납부 안내",
                "이번 달 월세 납부일이 다가왔습니다.",
                LocalDate.of(2025, 1, 15));
        outboxId = AdminNotifyRows.insertPendingOutbox(
                jdbcTemplate, notificationId, adminId, 1L, "sample-fcm-token-value-for-testing");
    }

    @Test
    void 어드민이_아웃박스_목록을_조회한다() throws Exception {
        mockMvc.perform(get("/v1/admin/notifications/outbox").header(HttpHeaders.AUTHORIZATION, adminBearer))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.outboxes").isArray())
                .andExpect(jsonPath("$.outboxes.length()").value(org.hamcrest.Matchers.greaterThanOrEqualTo(1)))
                .andExpect(jsonPath("$.page").value(0))
                .andExpect(jsonPath("$.size").value(20));

        mockMvc.perform(get("/v1/admin/notifications/outbox")
                        .param("userId", String.valueOf(adminId))
                        .param("status", "PENDING")
                        .header(HttpHeaders.AUTHORIZATION, adminBearer))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.outboxes.length()").value(1))
                .andExpect(jsonPath("$.outboxes[0].notificationOutboxEventId").value(outboxId))
                .andExpect(jsonPath("$.outboxes[0].tokenValue").value("sample-fcm..."))
                .andExpect(jsonPath("$.outboxes[0].status").value("PENDING"))
                .andExpect(jsonPath("$.outboxes[0].attempts").value(0));
    }

    @Test
    void 저장값에_없는_발송_상태로_거르면_400을_반환한다() throws Exception {
        mockMvc.perform(get("/v1/admin/notifications/outbox")
                        .param("status", "DELIVERED")
                        .header(HttpHeaders.AUTHORIZATION, adminBearer))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.type").value("/problems/query-param-invalid"));
    }

    @Test
    void 어드민이_인앱알림_목록을_조회한다() throws Exception {
        mockMvc.perform(get("/v1/admin/notifications").header(HttpHeaders.AUTHORIZATION, adminBearer))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.notifications").isArray())
                .andExpect(jsonPath("$.notifications.length()").value(org.hamcrest.Matchers.greaterThanOrEqualTo(1)))
                .andExpect(jsonPath("$.page").value(0))
                .andExpect(jsonPath("$.size").value(20));

        mockMvc.perform(get("/v1/admin/notifications")
                        .param("userId", String.valueOf(adminId))
                        .param("type", "DUE")
                        .param("isRead", "false")
                        .header(HttpHeaders.AUTHORIZATION, adminBearer))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.notifications.length()").value(1))
                .andExpect(jsonPath("$.notifications[0].tenantId").value(1))
                .andExpect(jsonPath("$.notifications[0].type").value("DUE"))
                .andExpect(jsonPath("$.notifications[0].title").value("월세 납부 안내"))
                .andExpect(jsonPath("$.notifications[0].content").value("이번 달 월세 납부일이 다가왔습니다."))
                .andExpect(jsonPath("$.notifications[0].sentAt").exists());
    }

    @Test
    void 어드민이_FAILED_아웃박스를_requeue한다() throws Exception {
        jdbcTemplate.update("""
                update notification_outbox
                set status = 'FAILED', attempts = 1, last_attempted_at = created_at,
                    last_error_code = 'FCM_ERROR', last_error_message = 'FCM 발송 실패'
                where notification_outbox_event_id = ?
                """, outboxId);

        mockMvc.perform(post("/v1/admin/notifications/outbox/{id}/requeue", outboxId)
                        .header(HttpHeaders.AUTHORIZATION, adminBearer))
                .andExpect(status().isOk())
                .andExpect(content().string(""));

        // 관리자 매핑이 바꾼 행을 저장 컬럼으로 다시 읽는다.
        entityManager.flush();
        assertThat(outboxRow())
                .containsEntry("status", "PENDING")
                .containsEntry("attempts", 0)
                .containsEntry("last_attempted_at", null)
                .containsEntry("last_error_code", null)
                .containsEntry("last_error_message", null);
    }

    @Test
    void SENT_상태_아웃박스_requeue시_409를_반환한다() throws Exception {
        jdbcTemplate.update(
                "update notification_outbox set status = 'SENT', attempts = 1 where notification_outbox_event_id = ?",
                outboxId);

        mockMvc.perform(post("/v1/admin/notifications/outbox/{id}/requeue", outboxId)
                        .header(HttpHeaders.AUTHORIZATION, adminBearer))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.type").value("/problems/outbox-not-requeueable"));
    }

    @Test
    void 존재하지_않는_아웃박스_requeue시_404를_반환한다() throws Exception {
        mockMvc.perform(post("/v1/admin/notifications/outbox/999999999/requeue")
                        .header(HttpHeaders.AUTHORIZATION, adminBearer))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.type").value("/problems/outbox-not-found"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"0", "-1"})
    void 양수가_아닌_dispatch_size는_발송_전에_400을_반환한다(String size) throws Exception {
        // 예전에는 서비스의 IllegalArgumentException이 처리되지 않은 예외(500)가 됐다.
        mockMvc.perform(post("/v1/admin/notifications/dispatch")
                        .param("size", size)
                        .header(HttpHeaders.AUTHORIZATION, adminBearer))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.type").value("/problems/query-param-invalid"));

        entityManager.flush();
        assertThat(outboxRow()).containsEntry("status", "PENDING");
    }

    @Test
    void 어드민이_수동_dispatch를_실행한다() throws Exception {
        // 최대 100을 넘는 size도 거부(4xx)하지 않고 서비스에서 클램프한다
        mockMvc.perform(post("/v1/admin/notifications/dispatch")
                        .param("size", "200")
                        .header(HttpHeaders.AUTHORIZATION, adminBearer))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.processed").value(1))
                .andExpect(jsonPath("$.sent").value(0))
                .andExpect(jsonPath("$.failed").value(0))
                .andExpect(jsonPath("$.skipped").value(1))
                .andExpect(jsonPath("$.alreadyClaimed").value(0));

        // 발송일이 지난 납부일 알림은 보내지 않고 건너뜀으로 끝낸다.
        entityManager.flush();
        assertThat(outboxRow())
                .containsEntry("status", "SKIPPED")
                .containsEntry("attempts", 0)
                .containsEntry("last_error_message", "발송일이 지난 알림");
    }

    @Test
    void 처리할_대기열이_없으면_dispatch_집계는_모두_0이다() throws Exception {
        jdbcTemplate.update(
                "UPDATE notification_outbox SET status = 'SENT' WHERE notification_outbox_event_id = ?", outboxId);

        mockMvc.perform(post("/v1/admin/notifications/dispatch").header(HttpHeaders.AUTHORIZATION, adminBearer))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.processed").value(0))
                .andExpect(jsonPath("$.sent").value(0))
                .andExpect(jsonPath("$.failed").value(0))
                .andExpect(jsonPath("$.skipped").value(0))
                .andExpect(jsonPath("$.alreadyClaimed").value(0));
    }

    @Test
    void 수동_dispatch는_성공과_실패와_준비중_제외를_구분해서_반환한다() throws Exception {
        long notificationId = AdminNotifyRows.insertNotification(
                jdbcTemplate,
                adminId,
                null,
                AdminNotificationType.CUSTOM,
                "안내",
                "운영 안내",
                LocalDate.now(java.time.ZoneId.of("Asia/Seoul")));
        String firstToken = UUID.randomUUID().toString();
        String secondToken = UUID.randomUUID().toString();
        long firstTokenId = AdminNotifyRows.insertFcmToken(jdbcTemplate, adminId, firstToken, AdminPlatform.ANDROID);
        long secondTokenId = AdminNotifyRows.insertFcmToken(jdbcTemplate, adminId, secondToken, AdminPlatform.IOS);
        long firstOutbox =
                AdminNotifyRows.insertPendingOutbox(jdbcTemplate, notificationId, adminId, firstTokenId, firstToken);
        long secondOutbox =
                AdminNotifyRows.insertPendingOutbox(jdbcTemplate, notificationId, adminId, secondTokenId, secondToken);
        given(adminFcmClient.sendEach(any()))
                .willReturn(List.of(
                        AdminPushSendResult.success("message-id"),
                        AdminPushSendResult.retryableFailure("UNAVAILABLE", "전송 실패")));

        mockMvc.perform(post("/v1/admin/notifications/dispatch").header(HttpHeaders.AUTHORIZATION, adminBearer))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.processed").value(3))
                .andExpect(jsonPath("$.sent").value(1))
                .andExpect(jsonPath("$.failed").value(1))
                .andExpect(jsonPath("$.skipped").value(1))
                .andExpect(jsonPath("$.alreadyClaimed").value(0));

        entityManager.flush();
        assertThat(jdbcTemplate.queryForList(
                        "SELECT status FROM notification_outbox WHERE notification_outbox_event_id IN (?, ?)",
                        String.class,
                        firstOutbox,
                        secondOutbox))
                .containsExactlyInAnyOrder("SENT", "FAILED");
    }

    @Test
    void 어드민이_커스텀_알림을_적재하고_활성_토큰으로_바로_보낸다() throws Exception {
        String tokenValue = UUID.randomUUID().toString();
        long tokenId = AdminNotifyRows.insertFcmToken(jdbcTemplate, adminId, tokenValue, AdminPlatform.ANDROID);
        given(adminFcmClient.sendEach(any())).willReturn(List.of(AdminPushSendResult.success("message-id")));

        String response = mockMvc.perform(post("/v1/admin/notifications/send")
                        .header(HttpHeaders.AUTHORIZATION, adminBearer)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"userId\":" + adminId + ",\"title\":\"점검 안내\",\"body\":\"오늘 밤 점검합니다.\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.notificationId").isNumber())
                .andExpect(jsonPath("$.sent").value(1))
                .andExpect(jsonPath("$.failed").value(0))
                .andExpect(jsonPath("$.skipped").value(0))
                .andExpect(jsonPath("$.alreadyClaimed").value(0))
                .andReturn()
                .getResponse()
                .getContentAsString();
        long notificationId = Long.parseLong(response.replaceAll(".*\"notificationId\":(\\d+).*", "$1"));

        @SuppressWarnings("unchecked")
        ArgumentCaptor<List<AdminDispatchMessage>> messages = ArgumentCaptor.forClass(List.class);
        verify(adminFcmClient).sendEach(messages.capture());
        assertThat(messages.getValue()).singleElement().satisfies(message -> {
            assertThat(message.tokenValue()).isEqualTo(tokenValue);
            // payload 없이 알림 제목·본문과 알림 식별 data로 보낸다. 앱이 읽는 계약이다.
            assertThat(message.content())
                    .isEqualTo(new AdminPushMessage(
                            "점검 안내",
                            "오늘 밤 점검합니다.",
                            Map.of(
                                    "notificationId",
                                    Long.toString(notificationId),
                                    "type",
                                    "CUSTOM",
                                    "targetDate",
                                    LocalDate.now(java.time.ZoneId.of("Asia/Seoul"))
                                            .toString())));
        });

        entityManager.flush();
        Map<String, Object> notification = jdbcTemplate.queryForMap(
                "select user_id, tenant_id, type, title, content, is_read, days_after_due_date from notifications"
                        + " where notification_id = ?",
                notificationId);
        assertThat(notification)
                .containsEntry("user_id", adminId)
                .containsEntry("tenant_id", null)
                .containsEntry("type", "CUSTOM")
                .containsEntry("content", "오늘 밤 점검합니다.")
                .containsEntry("is_read", false)
                .containsEntry("days_after_due_date", null);
        Map<String, Object> outbox = jdbcTemplate.queryForMap(
                "select fcm_token_id, token_value, payload_json, status, attempts, sent_at from notification_outbox"
                        + " where notification_id = ?",
                notificationId);
        assertThat(outbox)
                .containsEntry("fcm_token_id", tokenId)
                .containsEntry("token_value", tokenValue)
                .containsEntry("payload_json", null)
                .containsEntry("status", "SENT")
                .containsEntry("attempts", 1);
        assertThat(outbox.get("sent_at")).isNotNull();
    }

    @Test
    void 존재하지_않는_사용자에게는_커스텀_알림을_만들지_않는다() throws Exception {
        mockMvc.perform(post("/v1/admin/notifications/send")
                        .header(HttpHeaders.AUTHORIZATION, adminBearer)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"userId\":999999999,\"title\":\"점검 안내\",\"body\":\"오늘 밤 점검합니다.\"}"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.type").value("/problems/user-not-found"));

        assertThat(jdbcTemplate.queryForObject(
                        "select count(*) from notifications where user_id = 999999999", Long.class))
                .isZero();
    }

    private Map<String, Object> outboxRow() {
        return jdbcTemplate.queryForMap("""
                select status, attempts, last_attempted_at, last_error_code, last_error_message
                from notification_outbox where notification_outbox_event_id = ?
                """, outboxId);
    }
}
