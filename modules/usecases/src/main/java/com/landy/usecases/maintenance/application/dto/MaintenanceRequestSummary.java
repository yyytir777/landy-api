package com.landy.usecases.maintenance.application.dto;

import java.time.LocalDateTime;

import com.landy.usecases.maintenance.application.type.ExternalMaintenanceCategory;
import com.landy.usecases.maintenance.application.type.ExternalMaintenanceProcessingStatus;
import com.landy.usecases.maintenance.application.type.ExternalMaintenanceRequestStatus;

public record MaintenanceRequestSummary(
        Long requestId,
        ExternalMaintenanceCategory category,
        ExternalMaintenanceRequestStatus status,
        LocalDateTime submittedAt,
        LocalDateTime closesAt,
        LocalDateTime createdAt,
        MaintenanceCounts counts,
        ExternalMaintenanceProcessingStatus processingStatus,
        String processingReason,
        LocalDateTime processingUpdatedAt) {

    public static MaintenanceRequestSummary of(
            Long requestId,
            ExternalMaintenanceCategory category,
            ExternalMaintenanceRequestStatus status,
            LocalDateTime submittedAt,
            LocalDateTime closesAt,
            LocalDateTime createdAt,
            MaintenanceCounts counts,
            ExternalMaintenanceProcessingStatus processingStatus,
            String processingReason,
            LocalDateTime processingUpdatedAt) {
        return new MaintenanceRequestSummary(
                requestId,
                category,
                status,
                submittedAt,
                closesAt,
                createdAt,
                counts,
                processingStatus,
                processingReason,
                processingUpdatedAt);
    }
}
