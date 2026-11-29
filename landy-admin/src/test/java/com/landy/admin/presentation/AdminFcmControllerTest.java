package com.landy.admin.presentation;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.given;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.List;
import java.util.Map;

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
import com.landy.admin.application.dto.AdminPushContent;
import com.landy.admin.fixture.AdminAccountFixture;
import com.landy.admin.fixture.AdminFirebaseTestConfiguration;
import com.landy.admin.fixture.AdminUserRows;
import com.landy.admin.global.auth.AdminJwtCodec;
import com.landy.admin.infra.fcm.AdminFcmClient;
import com.landy.admin.infra.persistence.AdminUserAccountRepository;

@SpringBootTest(classes = AdminApplication.class)
@Import(AdminFirebaseTestConfiguration.class)
@Transactional
class AdminFcmControllerTest {

    @Autowired
    private WebApplicationContext context;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private AdminUserAccountRepository adminUserAccountRepository;

    @Autowired
    private AdminJwtCodec adminJwtCodec;

    @MockitoBean
    private AdminFcmClient adminFcmClient;

    private MockMvc mockMvc;
    private String adminBearer;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.webAppContextSetup(context).build();

        long adminId = AdminUserRows.insertUser(jdbcTemplate, "GOOGLE", "VERIFIED");
        AdminAccountFixture.grantAdmin(adminUserAccountRepository, adminId);
        adminBearer = "Bearer " + adminJwtCodec.issue(adminId).accessToken();
    }

    @Test
    void 어드민이_토픽으로_푸시를_발송한다() throws Exception {
        given(adminFcmClient.sendToTopic(eq("test-topic"), any(AdminPushContent.class)))
                .willReturn("message-id");

        mockMvc.perform(post("/v1/admin/fcm/topics/test-topic")
                        .header(HttpHeaders.AUTHORIZATION, adminBearer)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"content":{"title":"제목","body":"본문"}}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.messageId").value("message-id"));
    }

    @Test
    void 어드민이_토픽으로_silent_push를_발송한다() throws Exception {
        given(adminFcmClient.sendSilentPushToTopic(eq("silent-wakeup"), eq(Map.of("type", "SILENT_WAKEUP"))))
                .willReturn("message-id");

        mockMvc.perform(post("/v1/admin/fcm/topics/silent-wakeup/silent-push")
                        .header(HttpHeaders.AUTHORIZATION, adminBearer)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"data":{"type":"SILENT_WAKEUP"}}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.messageId").value("message-id"));
    }

    @Test
    void 어드민이_운영_silent_wakeup_경로로_발송한다() throws Exception {
        // 운영 배치와 같은 토픽에 날짜별 식별자를 담아 보낸다.
        given(adminFcmClient.sendSilentPushToTopic(
                        eq("silent-wakeup"),
                        argThat(payload -> "SILENT_WAKEUP".equals(payload.get("type"))
                                && payload.get("wakeupId").equals("SILENT_WAKEUP:" + payload.get("targetDate")))))
                .willReturn("message-id");

        mockMvc.perform(post("/v1/admin/fcm/silent-wakeup").header(HttpHeaders.AUTHORIZATION, adminBearer))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.messageId").value("message-id"));
    }

    @Test
    void 어드민이_토큰들을_토픽에_구독시킨다() throws Exception {
        given(adminFcmClient.subscribe(anyList(), eq("test-topic")))
                .willReturn(new AdminFcmTopicManagementResponse(2, 0, List.of()));

        mockMvc.perform(post("/v1/admin/fcm/topics/test-topic/subscriptions")
                        .header(HttpHeaders.AUTHORIZATION, adminBearer)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"tokens":["token-1","token-2"]}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.successCount").value(2))
                .andExpect(jsonPath("$.failureCount").value(0));
    }

    @Test
    void 어드민이_토큰들의_토픽_구독을_해제한다() throws Exception {
        given(adminFcmClient.unsubscribe(anyList(), eq("test-topic")))
                .willReturn(new AdminFcmTopicManagementResponse(1, 0, List.of()));

        mockMvc.perform(delete("/v1/admin/fcm/topics/test-topic/subscriptions")
                        .header(HttpHeaders.AUTHORIZATION, adminBearer)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"tokens":["token-1"]}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.successCount").value(1));
    }
}
