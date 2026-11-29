package com.landy.admin.implementation;

import java.util.UUID;

import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import lombok.RequiredArgsConstructor;

import com.landy.contractocr.application.dto.ContractOcrDraftValues;
import com.landy.contractocr.domain.entity.ContractOcrArtifactReference;
import com.landy.contractocr.domain.entity.ContractOcrStoredDocument;
import com.landy.contractocr.domain.type.ContractOcrStoredDocumentStatus;
import com.landy.contractocr.global.exception.ContractOcrErrorCode;
import com.landy.contractocr.global.exception.ContractOcrException;
import com.landy.contractocr.infra.persistence.ContractOcrDocumentRepository;
import com.landy.contractocr.infra.persistence.ContractOcrStoredDocumentRepository;
import com.landy.contractocr.infra.s3.ContractOcrDraftArtifactReader;

/**
 * 문서 소유자 범위에서 활성 보관본의 검수 draft를 찾는다. 검수 입력 상속, 등록 값 보완, 관리자 draft 열람이 같은 판정을 쓴다.
 *
 * <p>사용자 앱의 draft 조회와 같은 행을 같은 규칙으로 판정한다: 소유자의 삭제되지 않은 보관 행이 없으면 보관 문서 없음, 활성이
 * 아니면 초안 조회 불가다. 보관 중이거나 삭제 중인 draft는 읽지 않는다. S3 draft는 엄격하게 읽으므로 손상·저장소 장애는 그대로
 * 전달한다.
 */
@Component
@RequiredArgsConstructor
public class AdminContractStoredDraftReader {

    private final ContractOcrDocumentRepository contractOcrDocumentRepository;
    private final ContractOcrStoredDocumentRepository contractOcrStoredDocumentRepository;
    private final ContractOcrDraftArtifactReader contractOcrDraftArtifactReader;

    /** 소유자의 보관 문서가 활성일 때만 draft 파일 참조를 돌려준다. 파일은 호출자가 읽는다. */
    @Transactional(readOnly = true)
    public ContractOcrArtifactReference requireActiveDraft(Long userId, UUID documentId) {
        ContractOcrStoredDocument storedDocument = contractOcrStoredDocumentRepository
                .findByDocumentPublicIdAndUserIdAndDeletedAtIsNull(documentId, userId)
                .orElseThrow(
                        () -> ContractOcrException.of(ContractOcrErrorCode.CONTRACT_OCR_STORED_DOCUMENT_NOT_FOUND));
        if (storedDocument.getStatus() != ContractOcrStoredDocumentStatus.ACTIVE) {
            throw ContractOcrException.of(ContractOcrErrorCode.CONTRACT_OCR_DRAFT_NOT_AVAILABLE);
        }
        return storedDocument.draftReference();
    }

    /**
     * 같은 업로드 묶음에 속한 소유 문서의 활성 draft 값을 읽는다. 문서·보관 행 조회와 파일 읽기를 한 읽기 트랜잭션에서 수행한다.
     * 소유 범위를 벗어난 문서는 문서 없음이다.
     */
    @Transactional(readOnly = true)
    public ContractOcrDraftValues readOwnedDraft(Long userId, UUID jobId, UUID documentId) {
        contractOcrDocumentRepository
                .findByDocumentPublicIdAndDeletedAtIsNull(documentId)
                .filter(document -> document.getUserId().equals(userId))
                .filter(document -> document.getJobPublicId().equals(jobId))
                .orElseThrow(() -> ContractOcrException.of(ContractOcrErrorCode.CONTRACT_OCR_DOCUMENT_NOT_FOUND));
        ContractOcrArtifactReference draftReference = requireActiveDraft(userId, documentId);
        return contractOcrDraftArtifactReader.read(draftReference).values();
    }
}
