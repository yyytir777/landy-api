package com.landy.apis.rental.contract.presentation;

import java.util.List;

import org.springframework.stereotype.Component;

import com.landy.apis.rental.contract.presentation.dto.ContractUploadDocumentResponse;
import com.landy.apis.rental.contract.presentation.dto.ContractUploadFileResponse;
import com.landy.apis.rental.contract.presentation.dto.ContractUploadListResponse;
import com.landy.apis.rental.contract.presentation.dto.ContractUploadResponse;
import com.landy.apis.rental.contract.presentation.dto.ContractUploadSummary;
import com.landy.usecases.rental.contract.application.ContractJobPage;
import com.landy.usecases.rental.contract.application.dto.ContractJobCreationResult;
import com.landy.usecases.rental.contract.application.readmodel.ContractDocumentSnapshot;
import com.landy.usecases.rental.contract.application.readmodel.ContractJobSnapshot;
import com.landy.usecases.rental.contract.application.type.ExternalContractAnalysisStatus;
import com.landy.usecases.rental.contract.application.type.ExternalContractDecisionStatus;
import com.landy.usecases.rental.contract.application.type.ExternalContractJobStatus;

/** 계약서 업로드와 검수 결과를 사용자 HTTP 응답으로 조립한다. */
@Component
public class ContractUploadResponseAssembler {

    public ContractUploadResponse created(ContractJobCreationResult creation) {
        ContractJobSnapshot job = creation.job();
        List<ContractUploadDocumentResponse> createdDocuments = job.documents().stream()
                .map(document -> {
                    List<ContractUploadFileResponse> files = document.sources().stream()
                            .map(file -> ContractUploadFileResponse.of(
                                    file.sourceId(),
                                    file.sourceIndex(),
                                    file.contentType(),
                                    file.contentLength(),
                                    file.checksumSha256(),
                                    creation.uploadDescriptors().get(file.sourceId())))
                            .toList();
                    String status = documentStatus(document);
                    Long linkedTenantId = tenantId(document);
                    return ContractUploadDocumentResponse.of(
                            document.documentId(), document.documentIndex(), status, linkedTenantId, files);
                })
                .toList();
        String status = uploadStatus(job);
        return ContractUploadResponse.from(job, createdDocuments, status);
    }

    public ContractUploadResponse detail(ContractJobSnapshot job) {
        List<ContractUploadDocumentResponse> documents =
                job.documents().stream().map(this::document).toList();
        String status = uploadStatus(job);
        return ContractUploadResponse.from(job, documents, status);
    }

    /** 문서 결정과 검수 재요청 결과를 신규 경로의 검수 상태로 조립하며 저장소 내부 경로를 노출하지 않는다. */
    public ContractUploadDocumentResponse document(ContractDocumentSnapshot document) {
        String status = documentStatus(document);
        Long linkedTenantId = tenantId(document);
        List<ContractUploadFileResponse> files = document.sources().stream()
                .map(file -> ContractUploadFileResponse.of(
                        file.sourceId(),
                        file.sourceIndex(),
                        file.contentType(),
                        file.contentLength(),
                        file.checksumSha256(),
                        null))
                .toList();
        return ContractUploadDocumentResponse.of(
                document.documentId(), document.documentIndex(), status, linkedTenantId, files);
    }

    public ContractUploadListResponse list(ContractJobPage jobs, int page, int size) {
        List<ContractUploadSummary> summaries = jobs.items().stream()
                .map(job -> {
                    int registeredCount = count(job, ExternalContractDecisionStatus.REGISTERED);
                    int rejectedCount = count(job, ExternalContractDecisionStatus.DISCARDED);
                    String status = uploadStatus(job);
                    int totalDocuments = job.documents().size();
                    int pendingCount = totalDocuments - registeredCount - rejectedCount;
                    return ContractUploadSummary.of(
                            job.jobId(),
                            job.propertyId(),
                            status,
                            totalDocuments,
                            pendingCount,
                            registeredCount,
                            rejectedCount,
                            job.createdAt(),
                            job.updatedAt());
                })
                .toList();
        return ContractUploadListResponse.of(summaries, page, size, jobs.hasNext());
    }

    private String uploadStatus(ContractJobSnapshot job) {
        if (job.status() == ExternalContractJobStatus.UPLOADING) return "UPLOADING";
        return job.documents().stream()
                        .allMatch(document -> document.decisionStatus() != ExternalContractDecisionStatus.PENDING)
                ? "COMPLETED"
                : "SUBMITTED";
    }

    private String documentStatus(ContractDocumentSnapshot document) {
        return switch (document.decisionStatus()) {
            case REGISTERED -> "REGISTERED";
            case DISCARDED -> "REJECTED";
            case PENDING ->
                document.analysisStatus() == ExternalContractAnalysisStatus.UPLOADING ? "UPLOADING" : "PENDING_REVIEW";
        };
    }

    private Long tenantId(ContractDocumentSnapshot document) {
        return document.reviewState() == null ? null : document.reviewState().linkedTenantId();
    }

    private int count(ContractJobSnapshot job, ExternalContractDecisionStatus status) {
        return (int) job.documents().stream()
                .filter(document -> document.decisionStatus() == status)
                .count();
    }
}
