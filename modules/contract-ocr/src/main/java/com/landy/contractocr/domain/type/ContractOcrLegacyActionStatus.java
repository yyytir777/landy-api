package com.landy.contractocr.domain.type;

/** 이전 worker 결과의 후속 액션 outbox 실행 상태다. */
public enum ContractOcrLegacyActionStatus {
    PENDING,
    PROCESSING,
    FAILED,
    SUCCEEDED
}
