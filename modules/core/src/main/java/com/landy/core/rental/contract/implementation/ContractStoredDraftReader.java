package com.landy.core.rental.contract.implementation;

import org.springframework.stereotype.Component;

import lombok.RequiredArgsConstructor;

import com.landy.core.rental.contract.application.ContractDraftReader;
import com.landy.core.rental.contract.application.dto.ContractDraftArtifact;
import com.landy.core.rental.contract.domain.entity.ContractStoredDocument;
import com.landy.usecases.rental.contract.application.dto.ContractDraftResponse;
import com.landy.usecases.rental.contract.application.dto.ContractStoredDocumentDetailResponse;
import com.landy.usecases.rental.contract.application.type.ExternalContractStoredDocumentStatus;

/** 소유권 검증이 끝난 보관 문서의 draft를 읽어 상세 조회 결과를 만든다. */
@Component
@RequiredArgsConstructor
public class ContractStoredDraftReader {

    private final ContractDraftReader draftReader;

    /** 소유권 검증을 마친 보관 문서의 파일을 읽어 검수값과 경고를 상세 응답에 포함한다. */
    public ContractStoredDocumentDetailResponse read(ContractStoredDocument document) {
        ContractDraftArtifact artifact = draftReader.read(document.draftReference());
        ExternalContractStoredDocumentStatus status = ContractTypeMapper.toContract(document.getStatus());
        ContractDraftResponse draft = ContractDraftResponse.of(
                document.getDocumentPublicId(),
                document.getDraftRevision(),
                artifact.values(),
                artifact.warnings(),
                document.getUpdatedAt());
        return ContractStoredDocumentDetailResponse.of(
                document.getDocumentPublicId(),
                document.getPropertyId(),
                status,
                draft,
                document.getCreatedAt(),
                document.getUpdatedAt());
    }
}
