package com.landy.core.notification.implementation.device;

import java.util.List;

import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import lombok.RequiredArgsConstructor;

import com.landy.core.auth.implementation.AuthDeviceSessionCleaner;
import com.landy.core.notification.domain.entity.FcmToken;
import com.landy.core.notification.domain.event.FcmTokenDeactivatedEvent;
import com.landy.core.notification.domain.event.FcmTokenRegisteredEvent;
import com.landy.core.notification.domain.type.Platform;
import com.landy.core.notification.implementation.NotificationContractMapper;
import com.landy.core.notification.infra.persistence.FcmTokenRepository;
import com.landy.usecases.notification.application.dto.RegisterFcmTokenCommand;

@Component
@RequiredArgsConstructor
public class FcmTokenManager implements AuthDeviceSessionCleaner {

    private final FcmTokenRepository fcmTokenRepository;
    private final ApplicationEventPublisher applicationEventPublisher;

    /** 기기 토큰을 현재 로그인 사용자 소유로 등록·갱신하고 커밋 후 토픽 구독에 필요한 이벤트를 발행한다. */
    @Transactional
    public void registerFcmToken(Long userId, RegisterFcmTokenCommand command) {
        // 같은 기기 토큰이 다른 계정에 남아 있어도 현재 로그인 사용자 소유로 갱신한다.
        fcmTokenRepository.upsertByValue(
                userId, command.token(), command.platform().name());

        // Silent Push 발송을 위한 topic 구독은 커밋 후 비동기로 처리 (SilentWakeupSubscriptionListener)
        Platform platform = NotificationContractMapper.toDomain(command.platform());
        FcmTokenRegisteredEvent registeredEvent = new FcmTokenRegisteredEvent(command.token(), platform);
        applicationEventPublisher.publishEvent(registeredEvent);
    }

    /**
     * 유저의 모든 FCM 토큰을 물리 삭제한다. 로그아웃 · 회원 탈퇴 · 어드민 유저 삭제 공용.
     */
    @Transactional
    public void deleteAllFcmTokens(Long userId) {
        // silent wakeup 토픽 구독 해제는 커밋 후 비동기로 처리 (SilentWakeupSubscriptionListener)
        List<FcmToken> registeredTokens = fcmTokenRepository.findAllByUserId(userId);
        registeredTokens.forEach(fcmToken -> {
            FcmTokenDeactivatedEvent deactivatedEvent =
                    new FcmTokenDeactivatedEvent(fcmToken.getValue(), fcmToken.getPlatform());
            applicationEventPublisher.publishEvent(deactivatedEvent);
        });
        fcmTokenRepository.deleteAllByUserId(userId);
    }
}
