package com.landy.core.rental.contract.domain.type;

/**
 * 배포 전에 시작한 worker attempt의 queue, dispatch, processing, terminal 상태를 표현한다.
 * 문서의 {@code current_attempt_status} 컬럼 타입이며, 사용자 흐름은 이 컬럼을 비우기만 하고 값 전이는 contract-ocr가 기록한다.
 */
public enum ContractAttemptStatus {
    QUEUED,
    DISPATCHED,
    PROCESSING,
    FINALIZING,
    SUCCEEDED,
    FAILED
}
