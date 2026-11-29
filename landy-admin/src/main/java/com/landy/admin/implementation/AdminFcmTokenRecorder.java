package com.landy.admin.implementation;

import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import lombok.RequiredArgsConstructor;

import com.landy.admin.domain.entity.AdminFcmToken;

/**
 * 어드민 FCM 조작의 DB 쓰기를 짧은 트랜잭션으로 커밋한다.
 *
 * <p>별도 빈인 이유는 같은 클래스 안에서 부르면 프록시를 타지 않아 {@code @Transactional}이 무시되기 때문이다.
 * 토픽 구독 변경과 테스트 발송은 FCM 왕복을 사이에 두므로, 그 앞뒤 쓰기만 여기서 커밋한다.
 */
@Component
@RequiredArgsConstructor
public class AdminFcmTokenRecorder {

    private final AdminFcmTokenReader adminFcmTokenReader;
    private final AdminNotificationWriter adminNotificationWriter;

    /** 토픽 구독 결과를 토큰에 반영한다. 구독 변경이 성공한 뒤에만 부른다. */
    @Transactional
    public void recordSilentWakeupSubscription(Long fcmTokenId, boolean subscribed) {
        AdminFcmToken token = adminFcmTokenReader.requireActive(fcmTokenId);
        if (subscribed) {
            token.markSilentWakeupSubscribed();
        } else {
            token.markSilentWakeupUnsubscribed();
        }
    }

    /** 테스트 발송 이력을 먼저 남긴다. outbox는 만들지 않는다. 재시도 대상이 아닌 일회성 확인이다. */
    @Transactional
    public void recordTestNotification(Long userId, String title, String body) {
        adminNotificationWriter.appendInbox(userId, title, body);
    }
}
