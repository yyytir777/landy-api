package com.landy.admin.implementation;

import org.springframework.stereotype.Component;

import lombok.RequiredArgsConstructor;

import com.landy.contractocr.application.ContractOcrResultNotificationPort;

/**
 * contract-ocr의 계약서 결과 알림 포트를 관리자 알림 적재·발송에 연결한다.
 *
 * <p>적재는 호출 중인 문서 결정 트랜잭션에 참여해(MANDATORY) 결정·결과 적재 표시와 함께 커밋된다. 발송은 커밋 뒤 contract-ocr의
 * 결과 준비 리스너가 한 번 요청하며, 사용자 경로·배치와 같은 대기열 전체를 같은 규칙으로 최대 {@code batchSize}건 보낸다.
 */
@Component
@RequiredArgsConstructor
public class AdminContractResultNotificationAdapter implements ContractOcrResultNotificationPort {

    private final AdminContractResultNotificationAppender adminContractResultNotificationAppender;
    private final AdminNotificationOutboxDispatcher adminNotificationOutboxDispatcher;

    @Override
    public void enqueue(
            Long userId, String jobId, int registeredCount, int failedCount, Long tenantId, String documentId) {
        adminContractResultNotificationAppender.append(
                userId, jobId, registeredCount, failedCount, tenantId, documentId);
    }

    @Override
    public void enqueueRejection(Long userId, String jobId, String documentId, String notificationMessage) {
        adminContractResultNotificationAppender.appendRejection(userId, jobId, documentId, notificationMessage);
    }

    @Override
    public void dispatchReady(int batchSize) {
        adminNotificationOutboxDispatcher.dispatchBatch(batchSize);
    }
}
