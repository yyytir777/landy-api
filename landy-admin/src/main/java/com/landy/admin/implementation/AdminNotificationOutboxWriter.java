package com.landy.admin.implementation;

import java.util.List;

import org.springframework.stereotype.Component;

import lombok.RequiredArgsConstructor;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;

import com.landy.admin.domain.entity.AdminFcmToken;
import com.landy.admin.domain.entity.AdminNotification;
import com.landy.admin.domain.entity.AdminNotificationOutbox;
import com.landy.admin.domain.vo.AdminPushMessage;
import com.landy.admin.infra.persistence.AdminFcmTokenRepository;
import com.landy.admin.infra.persistence.AdminNotificationOutboxRepository;

/**
 * 관리자 알림 소유자의 활성 FCM 토큰별 outbox 행을 적재한다.
 *
 * <p>알림 저장과 같은 트랜잭션 안에서 호출해야 한다. 자체 트랜잭션을 열지 않으며, 알림과 outbox가 함께 커밋·롤백되어야 발송
 * 파이프라인의 원자성이 유지된다. 적재한 행은 사용자 경로·배치의 발송기도 같은 조건으로 선점하므로 초기 상태와
 * {@code payload_json} 형식({@link AdminPushMessage})을 사용자 경로와 같게 둔다.
 */
@Component
@RequiredArgsConstructor
public class AdminNotificationOutboxWriter {

    private final AdminFcmTokenRepository adminFcmTokenRepository;
    private final AdminNotificationOutboxRepository adminNotificationOutboxRepository;
    private final ObjectMapper objectMapper;

    /**
     * 알림 소유자의 활성 기기마다 발송할 outbox를 생성한다. 활성 토큰이 없으면 발송 예약을 만들지 않는다. 별도 푸시 내용은
     * outbox에 스냅샷해 재시도 때도 같은 내용을 보내고, {@code pushMessage}가 null이면 알림의 제목·본문으로 보낸다.
     */
    public List<AdminNotificationOutbox> writeForActiveTokens(
            AdminNotification notification, AdminPushMessage pushMessage) {
        List<AdminFcmToken> activeTokens =
                adminFcmTokenRepository.findAllByUserIdAndDeletedAtIsNull(notification.getUserId());
        if (activeTokens.isEmpty()) {
            return List.of();
        }
        String payloadJson = pushMessage == null ? null : json(pushMessage);
        List<AdminNotificationOutbox> outboxes = activeTokens.stream()
                .map(token -> AdminNotificationOutbox.pending(
                        notification.getNotificationId(),
                        notification.getUserId(),
                        token.getFcmTokenId(),
                        token.getValue(),
                        payloadJson))
                .toList();
        adminNotificationOutboxRepository.saveAll(outboxes);
        return outboxes;
    }

    /** 재시도 중 내용이 달라지지 않도록 푸시 내용을 JSON으로 저장한다. 직렬화 실패는 전파해 불완전한 outbox 적재를 막는다. */
    private String json(AdminPushMessage pushMessage) {
        try {
            return objectMapper.writeValueAsString(pushMessage);
        } catch (JacksonException exception) {
            throw new IllegalStateException("알림 outbox payload를 직렬화할 수 없습니다.", exception);
        }
    }
}
