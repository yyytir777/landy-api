package com.landy.core.rental.contract.implementation;

import com.landy.core.rental.contract.domain.entity.ContractStoredDocument;
import com.landy.usecases.rental.contract.application.dto.ContractStoredDocumentSummary;
import com.landy.usecases.rental.contract.application.type.ExternalContractStoredDocumentStatus;

/** 보관 문서의 저장 모델을 공개 결과로 바꿔 엔티티 의존을 업무 구현 안에 제한한다. */
public final class ContractStoredDocumentMapper {

    private ContractStoredDocumentMapper() {}

    /** 조회한 보관 문서의 상태와 감사 시각을 목록 계약에 그대로 옮긴다. 추가 조회는 하지 않는다. */
    public static ContractStoredDocumentSummary toSummary(ContractStoredDocument document) {
        ExternalContractStoredDocumentStatus status = ContractTypeMapper.toContract(document.getStatus());
        return ContractStoredDocumentSummary.of(
                document.getDocumentPublicId(),
                document.getPropertyId(),
                status,
                document.getDraftRevision(),
                document.getCreatedAt(),
                document.getUpdatedAt());
    }
}
