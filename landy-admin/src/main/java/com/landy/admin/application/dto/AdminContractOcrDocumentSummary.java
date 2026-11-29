package com.landy.admin.application.dto;

import java.time.LocalDateTime;

import com.landy.contractocr.domain.entity.ContractOcrDocument;
import com.landy.contractocr.domain.type.ContractOcrAnalysisStatus;
import com.landy.contractocr.domain.type.ContractOcrDecisionStatus;

public record AdminContractOcrDocumentSummary(
        String documentId,
        String jobId,
        Long userId,
        Long propertyId,
        ContractOcrAnalysisStatus analysisStatus,
        ContractOcrDecisionStatus decisionStatus,
        Long tenantId,
        LocalDateTime createdAt,
        LocalDateTime updatedAt) {

    public static AdminContractOcrDocumentSummary from(ContractOcrDocument document) {
        return new AdminContractOcrDocumentSummary(
                document.getDocumentPublicId().toString(),
                document.getJobPublicId().toString(),
                document.getUserId(),
                document.getPropertyId(),
                document.getAnalysisStatus(),
                document.getDecisionStatus(),
                document.getTenantId(),
                document.getCreatedAt(),
                document.getUpdatedAt());
    }
}
