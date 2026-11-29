package com.landy.contractocr.domain.type;

/**
 * DB commit 이후 재시도 가능한 형태로 수행할 S3 작업 종류다. {@code contract_storage_outbox.operation_type} 저장값이다.
 *
 * <p>사용자 경로의 처리기와 같은 파티션의 행을 서로 집을 수 있으므로 상수를 core와 같게 둔다.
 */
public enum ContractOcrStorageOperationType {
    PROMOTE_ARTIFACTS,
    PURGE_PREFIX
}
