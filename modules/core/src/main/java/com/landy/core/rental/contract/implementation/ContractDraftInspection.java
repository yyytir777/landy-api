package com.landy.core.rental.contract.implementation;

import java.util.UUID;

import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import lombok.RequiredArgsConstructor;

import com.landy.core.rental.contract.application.ContractDraftReader;
import com.landy.core.rental.contract.application.ContractStoredDocumentSnapshot;
import com.landy.core.rental.contract.application.dto.ContractDraftArtifact;
import com.landy.usecases.rental.contract.application.dto.ContractDraftResponse;

/** 소유권과 보관 상태를 확인하고 저장된 검수 draft를 읽는다. 기존 조회 트랜잭션 경계를 유지한다. */
@Component
@RequiredArgsConstructor
public class ContractDraftInspection {

    private final ContractStoredDocumentManager contractStoredDocumentManager;
    private final ContractDocumentReader documents;
    private final ContractDraftReader draftReader;

    /** 소유 문서에 활성 보관본이 있을 때만 해당 파일의 검수값과 revision을 읽는다. */
    @Transactional(readOnly = true)
    public ContractDraftResponse getDraft(Long userId, String jobId, String documentIdValue) {
        UUID documentId = ContractIdentifiers.parse(documentIdValue);
        UUID jobPublicId = ContractIdentifiers.parse(jobId);
        documents.requireOwned(userId, jobPublicId, documentId);
        ContractStoredDocumentSnapshot storedDocument =
                contractStoredDocumentManager.getActiveOwned(userId, documentId);
        ContractDraftArtifact artifact = draftReader.read(storedDocument.draftReference());
        return ContractDraftResponse.of(
                storedDocument.documentId(),
                storedDocument.draftRevision(),
                artifact.values(),
                artifact.warnings(),
                storedDocument.updatedAt());
    }
}
