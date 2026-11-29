package com.landy.core.notification.infra;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.willThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import com.landy.core.notification.application.device.SilentWakeupService;
import com.landy.core.notification.domain.event.FcmTokenDeactivatedEvent;
import com.landy.core.notification.domain.event.FcmTokenRegisteredEvent;
import com.landy.core.notification.domain.type.Platform;
import com.landy.core.notification.infra.persistence.FcmTokenRepository;

@ExtendWith(MockitoExtension.class)
class SilentWakeupSubscriptionListenerTest {

    @Mock
    private SilentWakeupService silentWakeupService;

    @Mock
    private FcmTokenRepository fcmTokenRepository;

    @InjectMocks
    private SilentWakeupSubscriptionListener listener;

    @Test
    void registeredAndroidTokenSubscribesAndMarksSnapshotWhenSubscriptionSucceeds() {
        given(silentWakeupService.subscribe("token-1")).willReturn(true);
        given(fcmTokenRepository.markSilentWakeupSubscribedByValue("token-1")).willReturn(1);

        listener.handle(new FcmTokenRegisteredEvent("token-1", Platform.ANDROID));

        verify(silentWakeupService).subscribe("token-1");
        verify(fcmTokenRepository).markSilentWakeupSubscribedByValue("token-1");
        verify(silentWakeupService, never()).unsubscribe(any());
    }

    @Test
    void registeredAndroidTokenDoesNotMarkSnapshotWhenSubscriptionFails() {
        given(silentWakeupService.subscribe("token-1")).willReturn(false);

        listener.handle(new FcmTokenRegisteredEvent("token-1", Platform.ANDROID));

        verify(fcmTokenRepository, never()).markSilentWakeupSubscribedByValue(any());
    }

    @Test
    void registeredTokenUnsubscribesToCompensateWhenTokenDeletedDuringSubscription() {
        given(silentWakeupService.subscribe("token-1")).willReturn(true);
        given(fcmTokenRepository.markSilentWakeupSubscribedByValue("token-1")).willReturn(0);

        listener.handle(new FcmTokenRegisteredEvent("token-1", Platform.ANDROID));

        verify(silentWakeupService).unsubscribe("token-1");
    }

    @Test
    void registeredIosTokenIsIgnored() {
        listener.handle(new FcmTokenRegisteredEvent("token-1", Platform.IOS));

        verifyNoInteractions(silentWakeupService, fcmTokenRepository);
    }

    @Test
    void registeredTokenSnapshotUpdateFailureDoesNotPropagate() {
        given(silentWakeupService.subscribe("token-1")).willReturn(true);
        willThrow(new RuntimeException("db down"))
                .given(fcmTokenRepository)
                .markSilentWakeupSubscribedByValue("token-1");

        assertThatCode(() -> listener.handle(new FcmTokenRegisteredEvent("token-1", Platform.ANDROID)))
                .doesNotThrowAnyException();
    }

    @Test
    void deactivatedAndroidTokenUnsubscribes() {
        given(fcmTokenRepository.existsByValueAndDeletedAtIsNull("token-1")).willReturn(false);

        listener.handle(new FcmTokenDeactivatedEvent("token-1", Platform.ANDROID));

        verify(silentWakeupService).unsubscribe("token-1");
    }

    @Test
    void deactivatedTokenKeepsSubscriptionWhenReRegisteredMeanwhile() {
        given(fcmTokenRepository.existsByValueAndDeletedAtIsNull("token-1")).willReturn(true);

        listener.handle(new FcmTokenDeactivatedEvent("token-1", Platform.ANDROID));

        verify(silentWakeupService, never()).unsubscribe(any());
    }

    @Test
    void deactivatedIosTokenIsIgnored() {
        listener.handle(new FcmTokenDeactivatedEvent("token-1", Platform.IOS));

        verifyNoInteractions(silentWakeupService, fcmTokenRepository);
    }
}
