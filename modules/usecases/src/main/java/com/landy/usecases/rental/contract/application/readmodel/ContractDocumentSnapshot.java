package com.landy.usecases.rental.contract.application.readmodel;

import java.time.Instant;
import java.util.List;

import com.landy.usecases.rental.contract.application.type.ExternalContractAnalysisStage;
import com.landy.usecases.rental.contract.application.type.ExternalContractAnalysisStatus;
import com.landy.usecases.rental.contract.application.type.ExternalContractDecisionStatus;

/**
 * document entity와 source 목록을 앱 응답 조립에 맞게 펼친 순수 읽기 모델이다.
 */
public record ContractDocumentSnapshot(
        String documentId,
        int documentIndex,
        ExternalContractAnalysisStatus analysisStatus,
        ExternalContractAnalysisStage analysisStage,
        ExternalContractDecisionStatus decisionStatus,
        ContractDocumentError error,
        Instant retryAvailableAt,
        ContractReviewState reviewState,
        List<ContractSourceSnapshot> sources,
        Instant createdAt,
        Instant updatedAt) {

    public ContractDocumentSnapshot {
        sources = List.copyOf(sources);
    }
}
