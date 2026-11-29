package com.landy.usecases.rental.contract.application.dto;

import java.time.LocalDateTime;
import java.util.UUID;

import com.landy.usecases.rental.contract.application.type.ExternalContractStoredDocumentStatus;

/**
 * 보관된 계약서 목록에서 한 줄로 보여줄 document 요약 정보다.
 */
public record ContractStoredDocumentSummary(
        UUID documentId,
        Long propertyId,
        ExternalContractStoredDocumentStatus status,
        int latestDraftRevision,
        LocalDateTime createdAt,
        LocalDateTime updatedAt) {

    public static ContractStoredDocumentSummary of(
            UUID documentId,
            Long propertyId,
            ExternalContractStoredDocumentStatus status,
            int latestDraftRevision,
            LocalDateTime createdAt,
            LocalDateTime updatedAt) {
        return new ContractStoredDocumentSummary(
                documentId, propertyId, status, latestDraftRevision, createdAt, updatedAt);
    }
}
