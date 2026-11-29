package com.landy.apis.rental.contract.presentation.dto;

import java.time.Instant;

public record ContractUploadSummary(
        String uploadId,
        Long propertyId,
        String status,
        int totalDocuments,
        int pendingDocuments,
        int registeredDocuments,
        int rejectedDocuments,
        Instant createdAt,
        Instant updatedAt) {

    public static ContractUploadSummary of(
            String uploadId,
            Long propertyId,
            String status,
            int totalDocuments,
            int pendingDocuments,
            int registeredDocuments,
            int rejectedDocuments,
            Instant createdAt,
            Instant updatedAt) {
        return new ContractUploadSummary(
                uploadId,
                propertyId,
                status,
                totalDocuments,
                pendingDocuments,
                registeredDocuments,
                rejectedDocuments,
                createdAt,
                updatedAt);
    }
}
