package com.landy.admin.implementation;

import java.util.List;
import java.util.UUID;

import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import lombok.RequiredArgsConstructor;

import com.landy.contractocr.domain.entity.ContractOcrDocument;
import com.landy.contractocr.domain.type.ContractOcrDecisionStatus;
import com.landy.contractocr.global.exception.ContractOcrErrorCode;
import com.landy.contractocr.global.exception.ContractOcrException;
import com.landy.contractocr.infra.persistence.ContractOcrDocumentRepository;
import com.landy.contractocr.infra.persistence.ContractOcrJobRepository;

/**
 * 문서 결정 뒤 업로드 묶음의 현재 결정 상태를 조회한다. 등록 트랜잭션과 외부 I/O를 묶지 않는다.
 *
 * <p>문서 소유자의 삭제되지 않은 업로드 묶음이 없으면 작업 없음이다. 다만 무알림 반려된 legacy 문서는 묶음이 없어도 저장된
 * 결정을 반환한다. 같은 묶음의 삭제되지 않은 문서가 모두 결정됐으면(문서가 없어도) 완료다.
 */
@Component
@RequiredArgsConstructor
public class AdminContractUploadStatusReader {

    private final AdminContractDocumentReader documents;
    private final ContractOcrJobRepository contractOcrJobRepository;
    private final ContractOcrDocumentRepository contractOcrDocumentRepository;

    /** 문서 처리 뒤 같은 업로드의 모든 문서 결정이 끝났는지 확인해 SUBMITTED 또는 COMPLETED를 반환한다. */
    @Transactional(readOnly = true)
    public String read(UUID documentId) {
        ContractOcrDocument document = documents.require(documentId);
        UUID jobId = document.getJobPublicId();
        boolean silentlyRejected = document.getDecisionStatus() == ContractOcrDecisionStatus.DISCARDED
                && document.isResultNotificationSuppressed();
        if (contractOcrJobRepository
                        .findByJobPublicIdAndUserIdAndDeletedAtIsNull(jobId, document.getUserId())
                        .isEmpty()
                && !silentlyRejected) {
            throw ContractOcrException.of(ContractOcrErrorCode.CONTRACT_OCR_JOB_NOT_FOUND);
        }
        List<ContractOcrDocument> uploadDocuments =
                contractOcrDocumentRepository.findAllByJobPublicIdAndDeletedAtIsNullOrderByDocumentIndexAsc(jobId);
        return uploadDocuments.stream().allMatch(item -> item.getDecisionStatus() != ContractOcrDecisionStatus.PENDING)
                ? "COMPLETED"
                : "SUBMITTED";
    }
}
