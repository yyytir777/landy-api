package com.landy.core.rental.contract.application;

/** 계약서 결정 트랜잭션에 알림을 적재하고 커밋 후 외부 발송을 요청하는 출력 포트다. */
public interface ContractResultNotifications {

    void enqueueResult(
            Long userId, String jobId, int registeredCount, int failedCount, Long tenantId, String documentId);

    /** 저장된 문서별 반려 안내를 기존 결과 알림과 같은 트랜잭션·이동 정보로 적재한다. */
    void enqueueRejection(Long userId, String jobId, String documentId, String notificationMessage);

    void dispatchReady(int batchSize);
}
