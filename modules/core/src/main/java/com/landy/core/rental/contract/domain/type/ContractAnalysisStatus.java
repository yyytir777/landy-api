package com.landy.core.rental.contract.domain.type;

/**
 * document 분석 상태를 앱이 polling할 수 있게 표현한다.
 */
public enum ContractAnalysisStatus {
    UPLOADING,
    QUEUED,
    PROCESSING,
    OCR_PROCESSING,
    LLM_PROCESSING,
    STORING,
    REVIEW_REQUIRED,
    RETRYABLE_FAILED,
    FINAL_FAILED
}
