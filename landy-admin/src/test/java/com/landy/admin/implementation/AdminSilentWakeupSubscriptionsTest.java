package com.landy.admin.implementation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.BDDMockito.given;

import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

import com.landy.admin.application.dto.AdminFcmTopicManagementResponse;
import com.landy.admin.global.exception.AdminErrorCode;
import com.landy.admin.global.exception.AdminException;
import com.landy.admin.infra.fcm.AdminFcmClient;

@ExtendWith({MockitoExtension.class, OutputCaptureExtension.class})
class AdminSilentWakeupSubscriptionsTest {

    private static final String TOPIC = "silent-wakeup";

    @Mock
    private AdminFcmClient adminFcmClient;

    @Test
    void subscribeSucceedsOnlyWhenProviderAcceptsTheToken() {
        given(adminFcmClient.subscribe(List.of("token-1"), TOPIC))
                .willReturn(new AdminFcmTopicManagementResponse(1, 0, List.of()));
        given(adminFcmClient.subscribe(List.of("token-2"), TOPIC))
                .willReturn(new AdminFcmTopicManagementResponse(0, 1, List.of()));

        assertThat(subscriptions().subscribe("token-1")).isTrue();
        assertThat(subscriptions().subscribe("token-2")).isFalse();
    }

    @Test
    void unsubscribeSucceedsOnlyWhenProviderAcceptsTheToken() {
        given(adminFcmClient.unsubscribe(List.of("token-1"), TOPIC))
                .willReturn(new AdminFcmTopicManagementResponse(1, 0, List.of()));
        given(adminFcmClient.unsubscribe(List.of("token-2"), TOPIC))
                .willReturn(new AdminFcmTopicManagementResponse(0, 1, List.of()));

        assertThat(subscriptions().unsubscribe("token-1")).isTrue();
        assertThat(subscriptions().unsubscribe("token-2")).isFalse();
    }

    @Test
    void fcmCallFailureIsReportedAsFalseWithWarning(CapturedOutput output) {
        given(adminFcmClient.subscribe(List.of("token-1"), TOPIC))
                .willThrow(AdminException.of(AdminErrorCode.FCM_FAILED));
        given(adminFcmClient.unsubscribe(List.of("token-1"), TOPIC))
                .willThrow(AdminException.of(AdminErrorCode.FCM_FAILED));

        assertThat(subscriptions().subscribe("token-1")).isFalse();
        assertThat(subscriptions().unsubscribe("token-1")).isFalse();
        assertThat(output).contains("WARN", "silent wakeup 토픽 구독 실패", "silent wakeup 토픽 구독 해제 실패");
    }

    @Test
    void otherBusinessFailuresAreNotSwallowed() {
        AdminException unexpected = AdminException.of(AdminErrorCode.INVALID_REQUEST);
        given(adminFcmClient.subscribe(List.of("token-1"), TOPIC)).willThrow(unexpected);
        given(adminFcmClient.unsubscribe(List.of("token-1"), TOPIC)).willThrow(unexpected);

        assertThatThrownBy(() -> subscriptions().subscribe("token-1")).isSameAs(unexpected);
        assertThatThrownBy(() -> subscriptions().unsubscribe("token-1")).isSameAs(unexpected);
    }

    private AdminSilentWakeupSubscriptions subscriptions() {
        return new AdminSilentWakeupSubscriptions(adminFcmClient, TOPIC);
    }
}
