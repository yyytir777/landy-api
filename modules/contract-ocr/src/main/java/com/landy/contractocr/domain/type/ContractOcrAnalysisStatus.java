package com.landy.contractocr.domain.type;

/**
 * 계약서 문서의 분석 진행 상태다. {@code contract_documents.analysis_status} 저장값이자 관리자 응답 값이다.
 *
 * <p>사용자 앱이 같은 행을 polling하므로 상수를 core와 같게 둔다.
 */
public enum ContractOcrAnalysisStatus {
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
