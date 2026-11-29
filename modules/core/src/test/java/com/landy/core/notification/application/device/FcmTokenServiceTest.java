package com.landy.core.notification.application.device;

import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.verify;

import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.context.ApplicationEventPublisher;

import com.landy.core.fixture.FcmTokenFixture;
import com.landy.core.notification.domain.event.FcmTokenDeactivatedEvent;
import com.landy.core.notification.domain.event.FcmTokenRegisteredEvent;
import com.landy.core.notification.domain.type.Platform;
import com.landy.core.notification.infra.persistence.FcmTokenRepository;
import com.landy.usecases.notification.application.dto.RegisterFcmTokenCommand;
import com.landy.usecases.notification.application.type.ExternalPlatform;

@ExtendWith(MockitoExtension.class)
class FcmTokenServiceTest {

    @Mock
    private FcmTokenRepository fcmTokenRepository;

    @Mock
    private ApplicationEventPublisher eventPublisher;

    @Test
    void registerFcmTokenUpsertsTokenByValueAndPublishesRegisteredEvent() {
        FcmTokenService fcmTokenService =
                new FcmTokenService(new com.landy.core.notification.implementation.device.FcmTokenManager(
                        fcmTokenRepository, eventPublisher));

        fcmTokenService.registerFcmToken(1L, new RegisterFcmTokenCommand("token-1", ExternalPlatform.ANDROID));

        verify(fcmTokenRepository).upsertByValue(1L, "token-1", "ANDROID");
        verify(eventPublisher).publishEvent(new FcmTokenRegisteredEvent("token-1", Platform.ANDROID));
    }

    @Test
    void deleteAllFcmTokensPublishesDeactivatedEventPerToken() {
        given(fcmTokenRepository.findAllByUserId(1L))
                .willReturn(List.of(
                        FcmTokenFixture.builder()
                                .userId(1L)
                                .value("token-1")
                                .platform(Platform.ANDROID)
                                .build(),
                        FcmTokenFixture.builder()
                                .userId(1L)
                                .value("token-2")
                                .platform(Platform.IOS)
                                .build()));
        com.landy.core.notification.implementation.device.FcmTokenManager fcmTokenManager =
                new com.landy.core.notification.implementation.device.FcmTokenManager(
                        fcmTokenRepository, eventPublisher);

        fcmTokenManager.deleteAllFcmTokens(1L);

        verify(fcmTokenRepository).deleteAllByUserId(1L);
        verify(eventPublisher).publishEvent(new FcmTokenDeactivatedEvent("token-1", Platform.ANDROID));
        verify(eventPublisher).publishEvent(new FcmTokenDeactivatedEvent("token-2", Platform.IOS));
    }
}
