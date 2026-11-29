package com.landy.core.notification.implementation.send;

import java.util.List;

import org.springframework.stereotype.Component;

import lombok.RequiredArgsConstructor;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;

import com.landy.core.notification.application.dto.PushContent;
import com.landy.core.notification.domain.entity.FcmToken;
import com.landy.core.notification.domain.entity.Notification;
import com.landy.core.notification.domain.entity.NotificationOutboxEvent;
import com.landy.core.notification.infra.persistence.FcmTokenRepository;
import com.landy.core.notification.infra.persistence.NotificationOutboxEventRepository;

/**
 * 사용자의 활성 FCM 토큰별 outbox 행을 적재한다.
 * 인앱 Notification과 같은 트랜잭션 안에서 호출해야 한다. 자체 트랜잭션을 열지 않으며,
 * 알림 저장과 outbox 적재가 함께 커밋·롤백되어야 발송 파이프라인의 원자성이 유지된다.
 */
@Component
@RequiredArgsConstructor
public class NotificationOutboxWriter {

    private final FcmTokenRepository fcmTokenRepository;
    private final NotificationOutboxEventRepository notificationOutboxEventRepository;
    private final ObjectMapper objectMapper;

    /**
     * 알림 소유자의 활성 기기마다 발송할 outbox를 생성한다. 활성 토큰이 없으면 발송 예약을 만들지 않는다.
     * 집계·결과 알림의 별도 푸시 내용은 outbox에 스냅샷해 재시도 때도 같은 내용을 보낼 수 있게 하고,
     * {@code pushContent}가 null이면 알림의 제목·본문으로 보낸다.
     */
    public List<NotificationOutboxEvent> writeForActiveTokens(Notification notification, PushContent pushContent) {
        List<FcmToken> activeTokens = fcmTokenRepository.findAllByUserIdAndDeletedAtIsNull(notification.getUserId());
        return write(notification, activeTokens, pushContent);
    }

    /**
     * 호출자가 미리 조회한 토큰 목록에 발송 예약을 생성해 토큰 재조회를 피한다. 여러 인앱 알림을 하나의 푸시로 묶을 때는
     * 생성 시점의 메시지를 모든 토큰 outbox에 동일하게 스냅샷하고, {@code pushContent}가 null이면 알림의 제목·본문으로 보낸다.
     */
    public List<NotificationOutboxEvent> write(
            Notification notification, List<FcmToken> fcmTokens, PushContent pushContent) {
        if (fcmTokens.isEmpty()) {
            return List.of();
        }
        String payloadJson = pushContent == null ? null : json(pushContent);
        List<NotificationOutboxEvent> outboxes = fcmTokens.stream()
                .map(token -> NotificationOutboxEvent.builder()
                        .notificationId(notification.getNotificationId())
                        .userId(notification.getUserId())
                        .fcmTokenId(token.getFcmTokenId())
                        .tokenValue(token.getValue())
                        .payloadJson(payloadJson)
                        .build())
                .toList();
        notificationOutboxEventRepository.saveAll(outboxes);
        return outboxes;
    }

    /** 재시도 중 내용이 달라지지 않도록 푸시 내용을 JSON으로 저장한다. 직렬화 실패는 전파해 불완전한 outbox 적재를 막는다. */
    private String json(PushContent pushContent) {
        try {
            return objectMapper.writeValueAsString(pushContent);
        } catch (JacksonException exception) {
            throw new IllegalStateException("알림 outbox payload를 직렬화할 수 없습니다.", exception);
        }
    }
}
