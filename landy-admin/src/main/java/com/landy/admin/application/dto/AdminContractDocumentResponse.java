package com.landy.admin.application.dto;

import java.time.LocalDateTime;

/** 검수 목록의 명칭을 업로드/문서로 제공한다. OCR 분석 결과와 검수 결정은 구분한다. */
public record AdminContractDocumentResponse(
        String documentId,
        String uploadId,
        Long userId,
        Long propertyId,
        String status,
        Long tenantId,
        LocalDateTime createdAt,
        LocalDateTime updatedAt,
        String userEmail,
        String userPhone,
        String tenantName,
        String tenantPhone,
        String propertyName,
        String roomNumber,
        String propertyAddress) {

    public AdminContractDocumentResponse(
            String documentId,
            String uploadId,
            Long userId,
            Long propertyId,
            String status,
            Long tenantId,
            LocalDateTime createdAt,
            LocalDateTime updatedAt) {
        this(
                documentId,
                uploadId,
                userId,
                propertyId,
                status,
                tenantId,
                createdAt,
                updatedAt,
                null,
                null,
                null,
                null,
                null,
                null,
                null);
    }

    public static AdminContractDocumentResponse from(AdminContractOcrDocumentSummary document) {
        String status = switch (document.decisionStatus()) {
            case REGISTERED -> "REGISTERED";
            case DISCARDED -> "REJECTED";
            case PENDING -> "PENDING_REVIEW";
        };
        return new AdminContractDocumentResponse(
                document.documentId(),
                document.jobId(),
                document.userId(),
                document.propertyId(),
                status,
                document.tenantId(),
                document.createdAt(),
                document.updatedAt());
    }
}
