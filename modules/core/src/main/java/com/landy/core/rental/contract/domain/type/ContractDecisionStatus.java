package com.landy.core.rental.contract.domain.type;

/**
 * 분석 완료 후 사용자가 document를 등록했는지 제외했는지 표현한다.
 */
public enum ContractDecisionStatus {
    PENDING,
    REGISTERED,
    DISCARDED
}
