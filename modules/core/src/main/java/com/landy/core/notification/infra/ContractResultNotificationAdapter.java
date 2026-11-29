package com.landy.core.notification.infra;

import org.springframework.stereotype.Component;

import lombok.RequiredArgsConstructor;

import com.landy.core.notification.implementation.ContractResultNotificationAppender;
import com.landy.core.notification.implementation.send.NotificationOutboxDispatcher;
import com.landy.core.rental.contract.application.ContractResultNotifications;

/**
 * 계약서 결과 포트를 notification implementation 작업에 직접 연결한다.
 * 알림 적재는 호출 중인 문서 결정 트랜잭션에 참여하고, 대기열 발송은 커밋 후 리스너가 요청한다.
 */
@Component
@RequiredArgsConstructor
public class ContractResultNotificationAdapter implements ContractResultNotifications {

    private final ContractResultNotificationAppender contractResultNotificationAppender;
    private final NotificationOutboxDispatcher notificationOutboxDispatcher;

    @Override
    public void enqueueResult(
            Long userId, String jobId, int registeredCount, int failedCount, Long tenantId, String documentId) {
        contractResultNotificationAppender.append(userId, jobId, registeredCount, failedCount, tenantId, documentId);
    }

    /** 저장된 개별 반려 안내문을 같은 문서 결정 트랜잭션에서 인앱 알림과 푸시에 적재한다. */
    @Override
    public void enqueueRejection(Long userId, String jobId, String documentId, String notificationMessage) {
        contractResultNotificationAppender.appendRejection(userId, jobId, documentId, notificationMessage);
    }

    @Override
    public void dispatchReady(int batchSize) {
        notificationOutboxDispatcher.dispatchBatch(batchSize);
    }
}
