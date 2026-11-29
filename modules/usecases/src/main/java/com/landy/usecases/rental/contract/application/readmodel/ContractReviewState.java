package com.landy.usecases.rental.contract.application.readmodel;

import com.landy.usecases.rental.contract.application.type.ExternalContractStoredDocumentStatus;

/**
 * 분석 완료 후 draft revision, warning, 연결 tenant 정보를 응답에 전달하는 읽기 모델이다.
 */
public record ContractReviewState(
        ExternalContractStoredDocumentStatus storedDocumentStatus,
        Long linkedTenantId,
        int draftRevision,
        int warningCount) {}
