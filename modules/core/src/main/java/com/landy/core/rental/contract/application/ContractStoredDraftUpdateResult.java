package com.landy.core.rental.contract.application;

/**
 * draft 교체 시 optimistic revision 검증 결과와 현재 stored document snapshot을 함께 반환한다.
 */
public record ContractStoredDraftUpdateResult(boolean updated, ContractStoredDocumentSnapshot currentDocument) {}
