package com.landy.contractocr.application;

/**
 * 계약서 job 결과를 사용자에게 알리는 출력 포트다. 사용자 알림·발송 outbox는 관리자 알림 영역이 소유하므로 landy-admin이
 * 구현한다.
 *
 * <p>{@link #enqueue}는 호출 중인 문서 결정 트랜잭션에 참여해야 한다(MANDATORY). 결과 알림이 문서 결정·결과 적재 표시와 한
 * 커밋으로 확정돼야 롤백 시 알림만 남거나 알림 없이 결정만 남는 경로가 생기지 않는다. 적재 형식(알림 type·제목·본문·push
 * data, 활성 토큰별 outbox)은 사용자 경로의 계약서 결과 알림과 같아야 한다. {@link #dispatchReady}는 커밋 뒤 한 번 호출되며 이
 * job의 행만이 아니라 준비된 알림 outbox 전체를 최대 {@code batchSize}건 선점해 보낸다. 실패해도 outbox는 남고 일일 알림 Job이
 * 다시 보낸다.
 */
public interface ContractOcrResultNotificationPort {

    void enqueue(Long userId, String jobId, int registeredCount, int failedCount, Long tenantId, String documentId);

    /** 묶음 집계와 분리해 관리자가 지정한 문서별 반려 문구를 같은 결과 트랜잭션에 적재한다. */
    void enqueueRejection(Long userId, String jobId, String documentId, String notificationMessage);

    void dispatchReady(int batchSize);
}
