package com.landy.core.rental.contract.domain.type;

/**
 * 원본 source의 업로드 대기, 업로드 확인, commit 상태를 표현한다.
 */
public enum ContractSourceStatus {
    AWAITING_UPLOAD,
    UPLOADED,
    COMMITTED
}
