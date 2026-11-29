package com.landy.admin.implementation;

import java.util.List;
import java.util.Set;
import java.util.UUID;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Component;

import lombok.RequiredArgsConstructor;

import com.landy.admin.application.dto.AdminContractDocumentSearchCriteria;
import com.landy.admin.application.dto.AdminContractOcrDocumentListResponse;
import com.landy.admin.application.dto.AdminContractOcrDocumentSummary;
import com.landy.admin.global.exception.AdminErrorCode;
import com.landy.admin.global.exception.AdminException;
import com.landy.admin.infra.persistence.AdminContractOcrDocumentQueryRepository;
import com.landy.contractocr.domain.entity.ContractOcrDocument;
import com.landy.contractocr.domain.type.ContractOcrAnalysisStatus;
import com.landy.contractocr.domain.type.ContractOcrDecisionStatus;
import com.landy.contractocr.global.exception.ContractOcrErrorCode;
import com.landy.contractocr.global.exception.ContractOcrException;
import com.landy.contractocr.infra.persistence.ContractOcrDocumentRepository;

@Component
@RequiredArgsConstructor
public class AdminContractDocumentReader {

    private static final List<ContractOcrAnalysisStatus> PENDING_STATUSES = List.of(
            ContractOcrAnalysisStatus.QUEUED,
            ContractOcrAnalysisStatus.PROCESSING,
            ContractOcrAnalysisStatus.STORING,
            ContractOcrAnalysisStatus.REVIEW_REQUIRED,
            ContractOcrAnalysisStatus.RETRYABLE_FAILED,
            ContractOcrAnalysisStatus.FINAL_FAILED);
    private static final List<ContractOcrDecisionStatus> COMPLETED_DECISIONS =
            List.of(ContractOcrDecisionStatus.REGISTERED, ContractOcrDecisionStatus.DISCARDED);

    private final ContractOcrDocumentRepository contractOcrDocumentRepository;
    private final AdminContractOcrDocumentQueryRepository adminContractOcrDocumentQueryRepository;

    /** 검수·원본 열람의 기준 문서를 확보하고 삭제되었거나 없는 문서는 동일한 문서 없음 오류로 처리한다. */
    public ContractOcrDocument require(UUID documentId) {
        return contractOcrDocumentRepository
                .findByDocumentPublicIdAndDeletedAtIsNull(documentId)
                .orElseThrow(() -> ContractOcrException.of(ContractOcrErrorCode.CONTRACT_OCR_DOCUMENT_NOT_FOUND));
    }

    /** 미결정 문서는 오래 기다린 순으로, 등록·반려된 문서는 최근 변경 순으로 조회한다. 업로드 묶음 필터는 두 목록에 동일하게 적용한다. */
    public AdminContractOcrDocumentListResponse getDocuments(String status, UUID uploadId, int page, int size) {
        Page<ContractOcrDocument> documentPage = switch (status) {
            case "pending" ->
                uploadId == null
                        ? adminContractOcrDocumentQueryRepository
                                .findAllByDecisionStatusAndAnalysisStatusInAndDeletedAtIsNullOrderByCreatedAtAsc(
                                        ContractOcrDecisionStatus.PENDING, PENDING_STATUSES, PageRequest.of(page, size))
                        : adminContractOcrDocumentQueryRepository
                                .findAllByJobPublicIdAndDecisionStatusAndAnalysisStatusInAndDeletedAtIsNullOrderByCreatedAtAsc(
                                        uploadId,
                                        ContractOcrDecisionStatus.PENDING,
                                        PENDING_STATUSES,
                                        PageRequest.of(page, size));
            case "completed" ->
                uploadId == null
                        ? adminContractOcrDocumentQueryRepository
                                .findAllByDecisionStatusInAndDeletedAtIsNullOrderByUpdatedAtDesc(
                                        COMPLETED_DECISIONS, PageRequest.of(page, size))
                        : adminContractOcrDocumentQueryRepository
                                .findAllByJobPublicIdAndDecisionStatusInAndDeletedAtIsNullOrderByUpdatedAtDesc(
                                        uploadId, COMPLETED_DECISIONS, PageRequest.of(page, size));
            default -> throw AdminException.of(AdminErrorCode.INVALID_REQUEST);
        };
        List<AdminContractOcrDocumentSummary> documentSummaries = documentPage.getContent().stream()
                .map(AdminContractOcrDocumentSummary::from)
                .toList();
        return AdminContractOcrDocumentListResponse.of(documentSummaries, page, size, documentPage.getTotalElements());
    }

    /** 직접 링크로 진입한 관리자에게도 삭제되지 않은 문서의 검수 상태와 연결 정보를 제공한다. */
    public AdminContractOcrDocumentSummary getDocument(UUID documentId) {
        return contractOcrDocumentRepository
                .findByDocumentPublicIdAndDeletedAtIsNull(documentId)
                .map(AdminContractOcrDocumentSummary::from)
                .orElseThrow(() -> ContractOcrException.of(ContractOcrErrorCode.CONTRACT_OCR_DOCUMENT_NOT_FOUND));
    }

    public AdminContractOcrDocumentListResponse getUploadDocuments(
            String status, UUID uploadId, AdminContractDocumentSearchCriteria search, int page, int size) {
        return getUploadDocuments(status, uploadId, search, page, size, Sort.unsorted());
    }

    public AdminContractOcrDocumentListResponse getUploadDocuments(
            String status,
            UUID uploadId,
            AdminContractDocumentSearchCriteria search,
            int page,
            int size,
            Sort requestedSort) {
        AdminSearchDates.validate(search.createdFrom(), search.createdTo());
        AdminSearchDates.validate(search.updatedFrom(), search.updatedTo());
        boolean pending = switch (status) {
            case "PENDING" -> true;
            case "COMPLETED" -> false;
            default -> throw AdminException.of(AdminErrorCode.INVALID_REQUEST);
        };
        ContractOcrDecisionStatus documentStatus = search.documentStatus() == null
                ? null
                : switch (search.documentStatus()) {
                    case "REGISTERED" -> ContractOcrDecisionStatus.REGISTERED;
                    case "REJECTED" -> ContractOcrDecisionStatus.DISCARDED;
                    default -> throw AdminException.of(AdminErrorCode.INVALID_REQUEST);
                };
        Sort fallback = Sort.by(
                pending ? Sort.Direction.ASC : Sort.Direction.DESC,
                pending ? "createdAt" : "updatedAt",
                "contractDocumentId");
        Pageable sortedPage = AdminPageSort.normalize(
                PageRequest.of(page, size, requestedSort),
                fallback,
                Set.of("contractDocumentId", "createdAt", "updatedAt"));
        Page<ContractOcrDocument> documentPage = adminContractOcrDocumentQueryRepository.findAllByAdminFilter(
                pending ? List.of(ContractOcrDecisionStatus.PENDING) : COMPLETED_DECISIONS,
                PENDING_STATUSES,
                pending,
                uploadId,
                search.userId(),
                search.propertyId(),
                search.tenantId(),
                documentStatus,
                AdminSearchDates.start(search.createdFrom()),
                AdminSearchDates.endExclusive(search.createdTo()),
                AdminSearchDates.start(search.updatedFrom()),
                AdminSearchDates.endExclusive(search.updatedTo()),
                sortedPage);
        List<AdminContractOcrDocumentSummary> summaries = documentPage.getContent().stream()
                .map(AdminContractOcrDocumentSummary::from)
                .toList();
        return AdminContractOcrDocumentListResponse.of(summaries, page, size, documentPage.getTotalElements());
    }
}
