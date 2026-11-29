package com.landy.contractocr.domain.type;

/**
 * 계약서 artifact 보관·삭제 outbox의 처리 상태다. {@code contract_storage_outbox.status} 저장값이다.
 *
 * <p>사용자 경로의 처리기와 같은 상태로 행을 선점하므로 상수를 core와 같게 둔다.
 */
public enum ContractOcrStorageOutboxStatus {
    PENDING,
    PROCESSING,
    FAILED,
    SUCCEEDED
}
