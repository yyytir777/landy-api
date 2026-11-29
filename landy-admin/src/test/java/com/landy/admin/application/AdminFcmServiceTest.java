package com.landy.admin.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import com.landy.admin.implementation.AdminFcmMessageSender;
import com.landy.admin.implementation.AdminFcmTopicManager;
import com.landy.admin.infra.fcm.AdminFcmClient;

@ExtendWith(MockitoExtension.class)
class AdminFcmServiceTest {

    private static final Clock CLOCK = Clock.fixed(Instant.parse("2026-09-01T20:00:00Z"), ZoneId.of("Asia/Seoul"));

    @Mock
    private AdminFcmClient adminFcmClient;

    @Test
    void scheduledPathTestUsesTodayDatedSilentWakeupPayload() {
        Map<String, String> payload = Map.of(
                "type", "SILENT_WAKEUP",
                "targetDate", "2026-09-02",
                "wakeupId", "SILENT_WAKEUP:2026-09-02");
        given(adminFcmClient.sendSilentPushToTopic("silent-wakeup", payload)).willReturn("message-id");
        AdminFcmService service = new AdminFcmService(
                new AdminFcmMessageSender(adminFcmClient, CLOCK, "silent-wakeup"), mock(AdminFcmTopicManager.class));

        assertThat(service.sendSilentWakeup().messageId()).isEqualTo("message-id");

        verify(adminFcmClient).sendSilentPushToTopic("silent-wakeup", payload);
    }
}
