package com.landy.usecases.rental.contract.application.type;

public enum ExternalContractAnalysisStatus {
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
