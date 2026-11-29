package com.landy.contractocr.domain.type;

/** worker가 처리 중인 분석 단계 이름이다. 문서·attempt의 {@code analysis_stage} 저장값이며 상수를 core와 같게 둔다. */
public enum ContractOcrAnalysisStage {
    ANALYSIS,
    OCR,
    LLM,
    STORAGE
}
