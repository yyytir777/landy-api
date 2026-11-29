package com.landy.core.rental.contract.domain.type;

/**
 * DB commit 이후 재시도 가능한 형태로 수행할 S3 작업 종류다.
 */
public enum ContractStorageOperationType {
    PROMOTE_ARTIFACTS,
    PURGE_PREFIX
}
