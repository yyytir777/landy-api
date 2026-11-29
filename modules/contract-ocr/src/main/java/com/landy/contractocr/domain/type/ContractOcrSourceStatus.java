package com.landy.contractocr.domain.type;

/** 원본 source의 업로드 대기, 업로드 확인, commit 상태다. {@code contract_sources.status} 저장값이며 상수를 core와 같게 둔다. */
public enum ContractOcrSourceStatus {
    AWAITING_UPLOAD,
    UPLOADED,
    COMMITTED
}
