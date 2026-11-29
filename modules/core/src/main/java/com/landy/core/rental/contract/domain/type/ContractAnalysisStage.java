package com.landy.core.rental.contract.domain.type;

/**
 * worker가 처리 중인 분석 단계 이름이다. 현재는 OCR과 LLM을 합친 ANALYSIS를 사용한다.
 */
public enum ContractAnalysisStage {
    ANALYSIS,
    OCR,
    LLM,
    STORAGE
}
