package com.landy.admin.presentation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.List;
import java.util.Map;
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
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.context.WebApplicationContext;

import com.landy.admin.AdminApplication;
import com.landy.admin.application.dto.AdminFcmTopicManagementResponse;
import com.landy.admin.domain.entity.AdminFcmToken;
import com.landy.admin.domain.type.AdminPlatform;
import com.landy.admin.fixture.AdminAccountFixture;
import com.landy.admin.fixture.AdminFirebaseTestConfiguration;
import com.landy.admin.fixture.AdminNotifyRows;
import com.landy.admin.fixture.AdminUserRows;
import com.landy.admin.global.auth.AdminJwtCodec;
import com.landy.admin.global.exception.AdminErrorCode;
import com.landy.admin.global.exception.AdminException;
import com.landy.admin.infra.fcm.AdminFcmClient;
import com.landy.admin.infra.persistence.AdminFcmTokenQueryRepository;
import com.landy.admin.infra.persistence.AdminUserAccountRepository;

/**
 * 등록 토큰 관리자 API의 HTTP 계약과 저장 결과를 확인한다. 토큰 행은 사용자 앱이 등록하므로 SQL로 직접 만들고, FCM 호출은
 * 관리자 FCM 클라이언트를 대체해 공급자 응답을 정한다.
 */
@SpringBootTest(classes = AdminApplication.class)
@Import(AdminFirebaseTestConfiguration.class)
@Transactional
class AdminFcmTokenControllerTest {

    private static final String SILENT_WAKEUP_TOPIC = "silent-wakeup";

    @Autowired
    private WebApplicationContext context;

    @Autowired
    private AdminUserAccountRepository adminUserAccountRepository;

    @Autowired
    private AdminFcmTokenQueryRepository adminFcmTokenQueryRepository;

    @Autowired
    private EntityManager entityManager;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private AdminJwtCodec adminJwtCodec;

    @MockitoBean
    private AdminFcmClient adminFcmClient;

    private MockMvc mockMvc;
    private String adminBearer;
    private Long adminId;
    private Long fcmTokenId;
    private String fcmTokenValue;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.webAppContextSetup(context).build();

        adminId = AdminUserRows.insertUser(jdbcTemplate, "GOOGLE", "VERIFIED");
        AdminAccountFixture.grantAdmin(adminUserAccountRepository, adminId);
        adminBearer = "Bearer " + adminJwtCodec.issue(adminId).accessToken();

        fcmTokenValue = UUID.randomUUID().toString();
        fcmTokenId = AdminNotifyRows.insertFcmToken(jdbcTemplate, adminId, fcmTokenValue, AdminPlatform.ANDROID);
    }

    @Test
    void 어드민이_FCM_토큰을_비활성화한다() throws Exception {
        mockMvc.perform(delete("/v1/admin/fcm-tokens/" + fcmTokenId).header(HttpHeaders.AUTHORIZATION, adminBearer))
                .andExpect(status().isNoContent());

        AdminFcmToken token = storedToken();
        assertThat(token.getDeletedAt()).isNotNull();
        assertThat(token.getUpdatedAt()).isAfterOrEqualTo(token.getDeletedAt());
        // 구독 표시는 그대로 둔다. 같은 값이 다시 등록되면 사용자 경로가 다시 구독한다.
        assertThat(token.getSilentWakeupSubscribed()).isFalse();
    }

    @Test
    void 존재하지_않는_FCM_토큰_삭제시_404를_반환한다() throws Exception {
        mockMvc.perform(delete("/v1/admin/fcm-tokens/999999999").header(HttpHeaders.AUTHORIZATION, adminBearer))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.type").value("/problems/fcm-token-not-found"));
    }

    @Test
    void 어드민이_silent_wakeup_구독을_켠다() throws Exception {
        given(adminFcmClient.subscribe(List.of(fcmTokenValue), SILENT_WAKEUP_TOPIC))
                .willReturn(new AdminFcmTopicManagementResponse(1, 0, List.of()));

        mockMvc.perform(patch("/v1/admin/fcm-tokens/" + fcmTokenId + "/silent-wakeup-subscription")
                        .header(HttpHeaders.AUTHORIZATION, adminBearer)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"subscribed\":true}"))
                .andExpect(status().isNoContent());

        assertThat(storedToken().getSilentWakeupSubscribed()).isTrue();
        verify(adminFcmClient).subscribe(List.of(fcmTokenValue), SILENT_WAKEUP_TOPIC);
    }

    @Test
    void 어드민이_silent_wakeup_구독을_끈다() throws Exception {
        adminFcmTokenQueryRepository
                .findByFcmTokenIdAndDeletedAtIsNull(fcmTokenId)
                .orElseThrow()
                .markSilentWakeupSubscribed();
        entityManager.flush();
        given(adminFcmClient.unsubscribe(List.of(fcmTokenValue), SILENT_WAKEUP_TOPIC))
                .willReturn(new AdminFcmTopicManagementResponse(1, 0, List.of()));

        mockMvc.perform(patch("/v1/admin/fcm-tokens/" + fcmTokenId + "/silent-wakeup-subscription")
                        .header(HttpHeaders.AUTHORIZATION, adminBearer)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"subscribed\":false}"))
                .andExpect(status().isNoContent());

        assertThat(storedToken().getSilentWakeupSubscribed()).isFalse();
        verify(adminFcmClient).unsubscribe(List.of(fcmTokenValue), SILENT_WAKEUP_TOPIC);
    }

    @Test
    void silent_wakeup_구독_변경을_공급자가_거절하면_502를_반환하고_상태를_바꾸지_않는다() throws Exception {
        given(adminFcmClient.subscribe(List.of(fcmTokenValue), SILENT_WAKEUP_TOPIC))
                .willReturn(new AdminFcmTopicManagementResponse(0, 1, List.of()));

        mockMvc.perform(patch("/v1/admin/fcm-tokens/" + fcmTokenId + "/silent-wakeup-subscription")
                        .header(HttpHeaders.AUTHORIZATION, adminBearer)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"subscribed\":true}"))
                .andExpect(status().isBadGateway())
                .andExpect(jsonPath("$.type").value("/problems/fcm-topic-subscription-failed"));

        assertThat(storedToken().getSilentWakeupSubscribed()).isFalse();
    }

    @Test
    void silent_wakeup_구독_변경_FCM_호출이_실패해도_502를_반환하고_상태를_바꾸지_않는다() throws Exception {
        given(adminFcmClient.subscribe(List.of(fcmTokenValue), SILENT_WAKEUP_TOPIC))
                .willThrow(AdminException.of(AdminErrorCode.FCM_FAILED));

        mockMvc.perform(patch("/v1/admin/fcm-tokens/" + fcmTokenId + "/silent-wakeup-subscription")
                        .header(HttpHeaders.AUTHORIZATION, adminBearer)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"subscribed\":true}"))
                .andExpect(status().isBadGateway())
                .andExpect(jsonPath("$.type").value("/problems/fcm-topic-subscription-failed"));

        assertThat(storedToken().getSilentWakeupSubscribed()).isFalse();
    }

    @Test
    void silent_wakeup_구독_변경은_ANDROID_토큰만_허용한다() throws Exception {
        long iosTokenId = AdminNotifyRows.insertFcmToken(
                jdbcTemplate, adminId, UUID.randomUUID().toString(), AdminPlatform.IOS);

        mockMvc.perform(patch("/v1/admin/fcm-tokens/" + iosTokenId + "/silent-wakeup-subscription")
                        .header(HttpHeaders.AUTHORIZATION, adminBearer)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"subscribed\":true}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.type").value("/problems/invalid-request"))
                .andExpect(jsonPath("$.detail").value("요청이 올바르지 않습니다."));

        verify(adminFcmClient, never()).subscribe(any(), any());
        verify(adminFcmClient, never()).unsubscribe(any(), any());
    }

    @Test
    void 어드민이_등록_토큰으로_테스트_푸시를_발송한다() throws Exception {
        given(adminFcmClient.sendToToken(fcmTokenValue, "제목", "본문")).willReturn("message-id");
        long outboxCountBefore = count("notification_outbox");

        mockMvc.perform(post("/v1/admin/fcm-tokens/" + fcmTokenId + "/test-messages")
                        .header(HttpHeaders.AUTHORIZATION, adminBearer)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"title\":\"제목\",\"body\":\"본문\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.messageId").value("message-id"));

        entityManager.flush();
        Map<String, Object> notification = notificationTitled("제목");
        assertThat(notification)
                .containsEntry("content", "본문")
                .containsEntry("type", "CUSTOM")
                .containsEntry("tenant_id", null)
                .containsEntry("is_read", false);
        assertThat(notification.get("target_date").toString())
                .isEqualTo(notification.get("sent_at").toString().substring(0, 10));
        assertThat(count("notification_outbox")).isEqualTo(outboxCountBefore);
    }

    @Test
    void 등록_토큰_테스트_푸시가_실패해도_CUSTOM_알림은_유지한다() throws Exception {
        given(adminFcmClient.sendToToken(fcmTokenValue, "실패 제목", "실패 본문"))
                .willThrow(AdminException.of(AdminErrorCode.FCM_FAILED));
        long outboxCountBefore = count("notification_outbox");

        mockMvc.perform(post("/v1/admin/fcm-tokens/" + fcmTokenId + "/test-messages")
                        .header(HttpHeaders.AUTHORIZATION, adminBearer)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"title\":\"실패 제목\",\"body\":\"실패 본문\"}"))
                .andExpect(status().isInternalServerError())
                .andExpect(jsonPath("$.type").value("/problems/fcm-failed"))
                .andExpect(jsonPath("$.detail").value("FCM 메시지 발송에 실패했습니다."));

        entityManager.flush();
        assertThat(notificationTitled("실패 제목"))
                .containsEntry("content", "실패 본문")
                .containsEntry("type", "CUSTOM");
        assertThat(count("notification_outbox")).isEqualTo(outboxCountBefore);
    }

    @Test
    void 어드민이_등록_ANDROID_토큰으로_silent_push를_테스트한다() throws Exception {
        given(adminFcmClient.sendSilentPushToToken(fcmTokenValue, Map.of("type", "SILENT_WAKEUP")))
                .willReturn("message-id");

        mockMvc.perform(post("/v1/admin/fcm-tokens/" + fcmTokenId + "/silent-messages")
                        .header(HttpHeaders.AUTHORIZATION, adminBearer))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.messageId").value("message-id"));

        verify(adminFcmClient).sendSilentPushToToken(fcmTokenValue, Map.of("type", "SILENT_WAKEUP"));
    }

    @Test
    void silent_push_테스트는_ANDROID_토큰만_허용한다() throws Exception {
        long iosTokenId = AdminNotifyRows.insertFcmToken(
                jdbcTemplate, adminId, UUID.randomUUID().toString(), AdminPlatform.IOS);

        mockMvc.perform(post("/v1/admin/fcm-tokens/" + iosTokenId + "/silent-messages")
                        .header(HttpHeaders.AUTHORIZATION, adminBearer))
                .andExpect(status().isBadRequest());

        verify(adminFcmClient, never()).sendSilentPushToToken(any(), any());
    }

    /** 관리자 변경이 실제 행에 반영됐는지 확인하려고 테스트 트랜잭션의 1차 캐시를 비운 뒤 관리자 매핑으로 다시 읽는다. */
    private AdminFcmToken storedToken() {
        entityManager.flush();
        entityManager.clear();
        return entityManager.find(AdminFcmToken.class, fcmTokenId);
    }

    private Map<String, Object> notificationTitled(String title) {
        return jdbcTemplate.queryForMap("""
                select content, type, tenant_id, is_read, target_date, sent_at from notifications
                where user_id = ? and title = ?
                """, adminId, title);
    }

    private long count(String table) {
        Long count = jdbcTemplate.queryForObject("select count(*) from " + table, Long.class);
        return count == null ? 0 : count;
    }
}
