package com.landy.contractocr.domain.type;

/** 분석 완료 후 문서를 등록했는지 제외했는지 나타낸다. {@code contract_documents.decision_status} 저장값이며 상수를 core와 같게 둔다. */
public enum ContractOcrDecisionStatus {
    PENDING,
    REGISTERED,
    DISCARDED
}
