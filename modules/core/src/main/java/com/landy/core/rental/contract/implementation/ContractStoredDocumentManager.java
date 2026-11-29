package com.landy.core.rental.contract.implementation;

import java.time.Clock;
import java.time.LocalDateTime;
import java.util.UUID;

import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import lombok.RequiredArgsConstructor;

import com.landy.core.rental.contract.application.ContractStoredDocumentSnapshot;
import com.landy.core.rental.contract.application.ContractStoredDraftUpdateResult;
import com.landy.core.rental.contract.domain.entity.ContractArtifactReference;
import com.landy.core.rental.contract.domain.entity.ContractDocument;
import com.landy.core.rental.contract.domain.entity.ContractStoredDocument;
import com.landy.core.rental.contract.domain.type.ContractStoredDocumentStatus;
import com.landy.core.rental.contract.infra.persistence.ContractDocumentRepository;
import com.landy.core.rental.contract.infra.persistence.ContractStoredDocumentRepository;
import com.landy.usecases.global.exception.BusinessException;
import com.landy.usecases.global.exception.ErrorCode;

/**
 * 보관 계약서의 활성 draft를 조회하고 사용자 수정으로 draft reference revision을 갱신한다.
 * 보관 행 생성·보존 대기는 관리자 검수와 이전 worker 결과가 contract-ocr의 같은 테이블 엔티티로 기록한다.
 */
@Component
@RequiredArgsConstructor
public class ContractStoredDocumentManager {

    private final ContractStoredDocumentRepository contractStoredDocumentRepository;
    private final ContractDocumentRepository contractDocumentRepository;
    private final ContractStorageOutboxAppender contractStorageOutboxAppender;
    private final Clock clock;

    /** 소유 보관 문서가 활성 상태일 때만 검수 파일 참조를 제공해 보존 중이거나 삭제 중인 draft 접근을 막는다. */
    @Transactional(readOnly = true)
    public ContractStoredDocumentSnapshot getActiveOwned(Long userId, UUID documentId) {
        ContractStoredDocument document = contractStoredDocumentRepository
                .findByDocumentPublicIdAndUserIdAndDeletedAtIsNull(documentId, userId)
                .orElseThrow(() -> BusinessException.of(ErrorCode.CONTRACT_OCR_STORED_DOCUMENT_NOT_FOUND));
        if (document.getStatus() != ContractStoredDocumentStatus.ACTIVE) {
            throw BusinessException.of(ErrorCode.CONTRACT_OCR_DRAFT_NOT_AVAILABLE);
        }
        return snapshot(document);
    }

    /** 예상 revision과 파일 참조가 모두 일치할 때만 새 draft로 교체한다. workflow의 revision과 보존 outbox도 같은 트랜잭션에서 갱신한다. */
    @Transactional
    public ContractStoredDraftUpdateResult replaceDraft(
            Long userId,
            UUID documentId,
            int expectedRevision,
            ContractArtifactReference expectedDraft,
            ContractArtifactReference nextDraft,
            int warningCount) {
        ContractStoredDocument document = contractStoredDocumentRepository
                .findOwnedForUpdate(documentId, userId)
                .orElseThrow(() -> BusinessException.of(ErrorCode.CONTRACT_OCR_STORED_DOCUMENT_NOT_FOUND));
        int nextRevision = expectedRevision + 1;
        // expected revision과 artifact reference를 함께 비교해 동시 수정의 마지막 쓰기 덮어쓰기를 막는다.
        boolean updated = document.replaceDraft(expectedRevision, expectedDraft, nextRevision, nextDraft, warningCount);
        if (updated) {
            // stored document와 workflow document의 revision, S3 보존 작업을 같은 트랜잭션에서 맞춘다.
            ContractDocument workflowDocument = contractDocumentRepository
                    .findByDocumentPublicIdForUpdate(documentId)
                    .orElseThrow(() -> BusinessException.of(ErrorCode.CONTRACT_OCR_DOCUMENT_NOT_FOUND));
            workflowDocument.updateDraftMetadata(nextRevision, warningCount);
            contractStorageOutboxAppender.enqueueDraftPromotion(documentId, nextRevision, nextDraft);
        }
        ContractStoredDocumentSnapshot currentDocument = snapshot(document);
        return new ContractStoredDraftUpdateResult(updated, currentDocument);
    }

    /** 보관 행을 파일 조회와 수정에 사용할 값 객체로 옮기며 아직 갱신 시각이 없으면 현재 시각을 사용한다. */
    ContractStoredDocumentSnapshot snapshot(ContractStoredDocument document) {
        return new ContractStoredDocumentSnapshot(
                document.getDocumentPublicId(),
                document.getUserId(),
                document.getPropertyId(),
                document.getS3Prefix(),
                document.getStatus(),
                document.draftReference(),
                document.getDraftRevision(),
                document.getWarningCount(),
                document.getCreatedAt(),
                document.getUpdatedAt() == null ? LocalDateTime.now(clock) : document.getUpdatedAt());
    }
}
