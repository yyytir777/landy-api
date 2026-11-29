package com.landy.usecases.rental.contract.application.dto;

import java.time.LocalDateTime;
import java.util.UUID;

import com.landy.usecases.rental.contract.application.type.ExternalContractStoredDocumentStatus;

/**
 * 보관된 계약서 상세 조회 응답으로 stored document 상태와 draft를 함께 전달한다.
 */
public record ContractStoredDocumentDetailResponse(
        UUID documentId,
        Long propertyId,
        ExternalContractStoredDocumentStatus status,
        ContractDraftResponse draft,
        LocalDateTime createdAt,
        LocalDateTime updatedAt) {

    public static ContractStoredDocumentDetailResponse of(
            UUID documentId,
            Long propertyId,
            ExternalContractStoredDocumentStatus status,
            ContractDraftResponse draft,
            LocalDateTime createdAt,
            LocalDateTime updatedAt) {
        return new ContractStoredDocumentDetailResponse(documentId, propertyId, status, draft, createdAt, updatedAt);
    }
}
