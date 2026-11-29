package com.landy.core.rental.contract.domain.type;

/**
 * 계약서 artifact 보관·삭제 outbox의 처리 상태다.
 */
public enum ContractStorageOutboxStatus {
    PENDING,
    PROCESSING,
    FAILED,
    SUCCEEDED
}
