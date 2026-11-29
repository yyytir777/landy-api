package com.landy.batch.notification.implementation.device;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.verify;

import java.time.LocalDate;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import com.landy.batch.notification.infra.batch.fcm.SilentWakeupFcmClient;

@ExtendWith(MockitoExtension.class)
class SilentWakeupSenderTest {

    @Mock
    private SilentWakeupFcmClient silentWakeupFcmClient;

    @Test
    void sendWakeupForDateAddsDeterministicWakeupIdentity() {
        Map<String, String> payload = Map.of(
                "type", "SILENT_WAKEUP",
                "targetDate", "2026-09-01",
                "wakeupId", "SILENT_WAKEUP:2026-09-01");
        given(silentWakeupFcmClient.sendSilentPushToTopic("silent-topic", payload))
                .willReturn("message-id");

        String messageId =
                new SilentWakeupSender(silentWakeupFcmClient, "silent-topic").sendWakeup(LocalDate.of(2026, 9, 1));

        assertThat(messageId).isEqualTo("message-id");
        verify(silentWakeupFcmClient).sendSilentPushToTopic("silent-topic", payload);
    }
}
