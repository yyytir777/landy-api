package com.landy.contractocr.domain.type;

/**
 * 배포 전에 시작한 worker attempt의 queue, dispatch, processing, terminal 상태다.
 *
 * <p>문서의 {@code current_attempt_status} 저장값이다. 사용자 흐름은 이 컬럼을 비우기만 하고 값 전이는 contract-ocr가
 * 기록하지만, 같은 행을 core가 읽으므로 상수를 core와 같게 둔다.
 */
public enum ContractOcrAttemptStatus {
    QUEUED,
    DISPATCHED,
    PROCESSING,
    FINALIZING,
    SUCCEEDED,
    FAILED
}
