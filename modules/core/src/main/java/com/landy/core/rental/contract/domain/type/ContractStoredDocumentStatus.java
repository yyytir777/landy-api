package com.landy.core.rental.contract.domain.type;

/**
 * 분석 결과 보관 document의 저장 중, 활성, 삭제 중 상태를 표현한다.
 */
public enum ContractStoredDocumentStatus {
    STORING,
    ACTIVE,
    DELETING
}
