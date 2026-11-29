package com.landy.apis.rental.contract.presentation.dto;

import java.time.Instant;
import java.util.List;

import com.fasterxml.jackson.annotation.JsonInclude;

import com.landy.usecases.rental.contract.application.readmodel.ContractJobSnapshot;

@JsonInclude(JsonInclude.Include.ALWAYS)
public record ContractUploadResponse(
        String uploadId,
        Long propertyId,
        String status,
        List<ContractUploadDocumentResponse> documents,
        Instant createdAt,
        Instant submittedAt,
        Instant completedAt,
        Instant expiresAt,
        Instant updatedAt) {

    public ContractUploadResponse {
        documents = List.copyOf(documents);
    }

    public static ContractUploadResponse from(
            ContractJobSnapshot job, List<ContractUploadDocumentResponse> documents, String status) {
        // 최종 결정·결과 알림과 함께 커밋된 marker를 우선하고, marker 없는 구 데이터만 분석 완료 시각을 쓴다.
        Instant completedAt = "COMPLETED".equals(status)
                ? job.decisionCompletedAt() != null ? job.decisionCompletedAt() : job.completedAt()
                : null;
        return new ContractUploadResponse(
                job.jobId(),
                job.propertyId(),
                status,
                documents,
                job.createdAt(),
                job.committedAt(),
                completedAt,
                job.expiresAt(),
                job.updatedAt());
    }
}
