package com.landy.contractocr.domain.type;

/** 선택적 OCR 분석의 상태이며 계약서의 검수·등록 상태와 독립적이다. */
public enum ContractOcrAnalysisState {
    QUEUED,
    PROCESSING,
    SUCCEEDED,
    FAILED,
    TIMED_OUT
}
