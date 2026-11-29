package com.landy.admin.application.dto;

import java.util.UUID;

public record AdminContractDocumentDecisionResponse(
        UUID documentId, String status, Long tenantId, String uploadStatus, Long propertyId) {

    public AdminContractDocumentDecisionResponse(UUID documentId, String status, Long tenantId, String uploadStatus) {
        this(documentId, status, tenantId, uploadStatus, null);
    }

    public static AdminContractDocumentDecisionResponse of(
            UUID documentId, String status, Long tenantId, String uploadStatus) {
        return new AdminContractDocumentDecisionResponse(documentId, status, tenantId, uploadStatus);
    }
}
