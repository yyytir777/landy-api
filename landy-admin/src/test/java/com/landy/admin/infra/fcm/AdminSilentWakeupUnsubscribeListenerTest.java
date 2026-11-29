package com.landy.admin.infra.fcm;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

import com.landy.admin.domain.event.AdminFcmTokenDeactivatedEvent;
import com.landy.admin.domain.type.AdminPlatform;
import com.landy.admin.implementation.AdminSilentWakeupSubscriptions;
import com.landy.admin.infra.persistence.AdminFcmTokenRepository;

@ExtendWith({MockitoExtension.class, OutputCaptureExtension.class})
class AdminSilentWakeupUnsubscribeListenerTest {

    @Mock
    private AdminSilentWakeupSubscriptions subscriptions;

    @Mock
    private AdminFcmTokenRepository fcmTokenRepository;

    @InjectMocks
    private AdminSilentWakeupUnsubscribeListener listener;

    @Test
    void unsubscribesAndroidTokenWithoutActiveRegistration() {
        given(fcmTokenRepository.existsByValueAndDeletedAtIsNull("token-1")).willReturn(false);

        listener.handle(new AdminFcmTokenDeactivatedEvent("token-1", AdminPlatform.ANDROID));

        verify(subscriptions).unsubscribe("token-1");
    }

    @Test
    void keepsSubscriptionWhenTheSameTokenWasRegisteredAgain() {
        given(fcmTokenRepository.existsByValueAndDeletedAtIsNull("token-1")).willReturn(true);

        listener.handle(new AdminFcmTokenDeactivatedEvent("token-1", AdminPlatform.ANDROID));

        verify(subscriptions, never()).unsubscribe("token-1");
    }

    @Test
    void ignoresPlatformsWithoutSilentWakeup() {
        listener.handle(new AdminFcmTokenDeactivatedEvent("token-1", AdminPlatform.IOS));

        verifyNoInteractions(subscriptions, fcmTokenRepository);
    }

    @Test
    void failuresAreLoggedAndSwallowed(CapturedOutput output) {
        given(fcmTokenRepository.existsByValueAndDeletedAtIsNull("token-1")).willReturn(false);
        given(subscriptions.unsubscribe("token-1")).willThrow(new IllegalStateException("fcm unavailable"));

        assertThatCode(() -> listener.handle(new AdminFcmTokenDeactivatedEvent("token-1", AdminPlatform.ANDROID)))
                .doesNotThrowAnyException();

        assertThat(output).contains("WARN", "silent wakeup 구독 해제 처리 실패");
    }
}
