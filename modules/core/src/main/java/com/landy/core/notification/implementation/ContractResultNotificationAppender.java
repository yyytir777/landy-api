package com.landy.core.notification.implementation;

import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import lombok.RequiredArgsConstructor;

import com.landy.core.notification.application.dto.PushContent;
import com.landy.core.notification.domain.entity.Notification;
import com.landy.core.notification.implementation.inbox.NotificationAppender;
import com.landy.core.notification.implementation.send.NotificationOutboxWriter;

/**
 * 계약서 job 결과 알림과 토큰별 outbox를 호출 중인 문서 결정 트랜잭션에 함께 적재한다.
 *
 * <p>{@code MANDATORY}인 이유는 결과 알림이 문서 결정·{@code resultNotifiedAt}과 한 커밋으로 확정돼야 하기 때문이다.
 * 결정이 롤백되면 알림·outbox도 남지 않고, 결정 없이 알림만 따로 커밋되는 경로도 없다. 발송은 커밋 뒤
 * {@code ContractResultReadyEvent} 리스너가 요청한다.
 */
@Component
@RequiredArgsConstructor
public class ContractResultNotificationAppender {

    private final ContractResultNotificationFactory contractResultNotificationFactory;
    private final NotificationAppender notificationAppender;
    private final NotificationOutboxWriter notificationOutboxWriter;

    /** 계약서 작업의 결과 마커와 알림·기기별 outbox가 함께 커밋되도록 호출자의 필수 트랜잭션에 참여한다. 직접 외부 푸시를 보내지는 않는다. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void append(
            Long userId, String jobId, int registeredCount, int failedCount, Long tenantId, String documentId) {
        Notification resultNotification =
                contractResultNotificationFactory.create(userId, tenantId, registeredCount, failedCount);
        Notification notification = notificationAppender.append(resultNotification);
        PushContent pushContent = contractResultNotificationFactory.pushContent(
                notification, jobId, registeredCount, failedCount, documentId);
        notificationOutboxWriter.writeForActiveTokens(notification, pushContent);
    }

    /** 저장된 개별 반려 안내를 인앱 본문과 푸시 본문에 동일하게 적재한다. 작업 집계 알림에는 다시 포함하지 않는다. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void appendRejection(Long userId, String jobId, String documentId, String notificationMessage) {
        Notification resultNotification =
                contractResultNotificationFactory.createRejection(userId, notificationMessage);
        Notification notification = notificationAppender.append(resultNotification);
        PushContent pushContent = contractResultNotificationFactory.pushContent(notification, jobId, 0, 1, documentId);
        notificationOutboxWriter.writeForActiveTokens(notification, pushContent);
    }
}
