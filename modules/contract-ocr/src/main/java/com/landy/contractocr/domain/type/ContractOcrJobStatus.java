package com.landy.contractocr.domain.type;

/** 업로드 묶음(job) 전체의 업로드, 처리 중, 완료 상태다. {@code contract_uploads.status} 저장값이며 상수를 core와 같게 둔다. */
public enum ContractOcrJobStatus {
    UPLOADING,
    PROCESSING,
    COMPLETED
}
