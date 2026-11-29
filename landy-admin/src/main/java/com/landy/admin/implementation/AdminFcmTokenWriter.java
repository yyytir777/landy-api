package com.landy.admin.implementation;

import java.time.Clock;
import java.time.LocalDateTime;

import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Component;

import lombok.RequiredArgsConstructor;

import com.landy.admin.domain.entity.AdminFcmToken;
import com.landy.admin.domain.event.AdminFcmTokenDeactivatedEvent;
import com.landy.admin.global.config.AdminClockConfig;

@Component
@RequiredArgsConstructor
public class AdminFcmTokenWriter {

    private final AdminFcmTokenReader tokens;
    private final ApplicationEventPublisher eventPublisher;

    @Qualifier(AdminClockConfig.ADMIN_CLOCK) private final Clock clock;

    /**
     * 토큰을 soft delete해 후속 발송에서 제외하고 토픽 구독 정리에 필요한 토큰·플랫폼 이벤트를 발행한다. 구독 해제는 커밋 뒤
     * {@code AdminSilentWakeupUnsubscribeListener}가 하므로 호출자의 트랜잭션 안에서 불러야 한다.
     */
    public void deactivate(Long fcmTokenId) {
        AdminFcmToken token = tokens.requireActive(fcmTokenId);
        LocalDateTime deletedAt = LocalDateTime.now(clock);
        token.markDeleted(deletedAt);
        AdminFcmTokenDeactivatedEvent deactivatedEvent =
                new AdminFcmTokenDeactivatedEvent(token.getValue(), token.getPlatform());
        eventPublisher.publishEvent(deactivatedEvent);
    }
}
