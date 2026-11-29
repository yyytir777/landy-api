package com.landy.core.rental.contract.application;

import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import lombok.RequiredArgsConstructor;

import com.landy.core.rental.contract.domain.entity.ContractStoredDocument;
import com.landy.core.rental.contract.implementation.ContractStoredDocumentDeletionWriter;
import com.landy.core.rental.contract.implementation.ContractStoredDocumentReader;
import com.landy.core.rental.contract.implementation.ContractStoredDraftReader;
import com.landy.usecases.rental.contract.application.ContractStoredDocumentUseCase;
import com.landy.usecases.rental.contract.application.dto.ContractStoredDocumentDetailResponse;
import com.landy.usecases.rental.contract.application.dto.ContractStoredDocumentListResponse;

/** 보관 계약서 조회와 삭제 접수를 조립한다. 조회는 읽기 전용, 삭제 상태 변경과 보존 작업 등록은 하나의 쓰기 트랜잭션으로 처리한다. */
@Service
@RequiredArgsConstructor
public class ContractStoredDocumentService implements ContractStoredDocumentUseCase {

    private final ContractStoredDocumentReader contractStoredDocumentReader;
    private final ContractStoredDraftReader contractStoredDraftReader;
    private final ContractStoredDocumentDeletionWriter contractStoredDocumentDeletionWriter;

    @Transactional(readOnly = true)
    @Override
    public ContractStoredDocumentListResponse getDocuments(Long userId, Long propertyId, int page, int size) {
        return contractStoredDocumentReader.getDocuments(userId, propertyId, page, size);
    }

    @Transactional(readOnly = true)
    @Override
    public ContractStoredDocumentDetailResponse getDocument(Long userId, UUID documentId) {
        ContractStoredDocument storedDocument = contractStoredDocumentReader.requireOwned(userId, documentId);
        return contractStoredDraftReader.read(storedDocument);
    }

    @Transactional
    @Override
    public void delete(Long userId, UUID documentId) {
        ContractStoredDocument storedDocument = contractStoredDocumentReader.lockForDeletion(userId, documentId);
        contractStoredDocumentDeletionWriter.enqueueDeletion(storedDocument, documentId);
    }
}
