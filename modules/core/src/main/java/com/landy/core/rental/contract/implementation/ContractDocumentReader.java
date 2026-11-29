package com.landy.core.rental.contract.implementation;

import java.util.List;
import java.util.UUID;

import org.springframework.stereotype.Component;

import lombok.RequiredArgsConstructor;

import com.landy.core.rental.contract.domain.entity.ContractDocument;
import com.landy.core.rental.contract.domain.entity.ContractSource;
import com.landy.core.rental.contract.infra.persistence.ContractDocumentRepository;
import com.landy.core.rental.contract.infra.persistence.ContractSourceRepository;
import com.landy.core.usage.implementation.UsageAllowanceManager;
import com.landy.usecases.global.exception.BusinessException;
import com.landy.usecases.global.exception.ErrorCode;
import com.landy.usecases.rental.contract.application.readmodel.ContractDocumentSnapshot;

/** 문서를 존재·소유자·업로드 작업 소속 조건으로 조회하거나 잠그고 응답 스냅샷으로 조립한다. 트랜잭션은 열지 않고 호출자의 트랜잭션에 참여한다. */
@Component
@RequiredArgsConstructor
public class ContractDocumentReader {

    private final UsageAllowanceManager usageAllowanceManager;

    private final ContractDocumentRepository documentRepository;
    private final ContractSourceRepository sourceRepository;
    private final ContractWorkflowMapper mapper;

    /** 사용자와 업로드 작업이 모두 일치하는 문서만 반환해 다른 업로드의 문서에 접근하지 못하게 한다. */
    public ContractDocument requireOwned(Long userId, UUID jobId, UUID documentId) {
        return documentRepository
                .findByDocumentPublicIdAndUserIdAndDeletedAtIsNull(documentId, userId)
                .filter(document -> document.getJobPublicId().equals(jobId))
                .orElseThrow(() -> BusinessException.of(ErrorCode.CONTRACT_OCR_DOCUMENT_NOT_FOUND));
    }

    /** 문서 결정을 변경하기 전에 행을 잠그고 사용자와 작업 소속을 함께 확인한다. */
    public ContractDocument lockOwned(Long userId, String jobId, UUID documentId) {
        usageAllowanceManager.lockAccount(userId);
        return documentRepository
                .findByDocumentPublicIdForUpdate(documentId)
                .filter(document -> document.getUserId().equals(userId))
                .filter(document -> document.getJobPublicId().equals(ContractIdentifiers.parse(jobId)))
                .orElseThrow(() -> BusinessException.of(ErrorCode.CONTRACT_OCR_DOCUMENT_NOT_FOUND));
    }

    /** 문서 원본을 인덱스 순서로 읽어 문서 상태와 함께 반환용 스냅샷으로 구성한다. */
    public ContractDocumentSnapshot snapshot(ContractDocument document) {
        List<ContractSource> sources =
                sourceRepository.findAllByDocumentPublicIdAndDeletedAtIsNullOrderBySourceIndexAsc(
                        document.getDocumentPublicId());
        return mapper.toDocument(document, sources);
    }

    /** 멱등 요청 재생에서도 소유권을 다시 확인한 뒤 문서의 현재 상태를 반환한다. */
    public ContractDocumentSnapshot loadDocument(Long userId, UUID jobId, UUID documentId) {
        ContractDocument document = requireOwned(userId, jobId, documentId);
        return snapshot(document);
    }
}
