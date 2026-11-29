package com.landy.usecases.maintenance.application.dto;

import java.time.LocalDateTime;
import java.util.List;

import com.landy.usecases.maintenance.application.type.ExternalMaintenanceCategory;
import com.landy.usecases.maintenance.application.type.ExternalMaintenanceCloseReason;
import com.landy.usecases.maintenance.application.type.ExternalMaintenanceProcessingStatus;
import com.landy.usecases.maintenance.application.type.ExternalMaintenanceRequestStatus;
import com.landy.usecases.maintenance.application.type.ExternalMaintenanceTiming;

public record MaintenanceRequestInfo(
        Long requestId,
        Long propertyId,
        ExternalMaintenanceCategory category,
        String description,
        String addressSnapshot,
        Double latitude,
        Double longitude,
        String locationDetail,
        ExternalMaintenanceTiming preferredTiming,
        List<Long> vendorIds,
        ExternalMaintenanceRequestStatus status,
        LocalDateTime submittedAt,
        LocalDateTime collectionStartedAt,
        LocalDateTime closesAt,
        LocalDateTime closedAt,
        ExternalMaintenanceCloseReason closeReason,
        LocalDateTime createdAt,
        ExternalMaintenanceProcessingStatus processingStatus,
        String processingReason,
        LocalDateTime processingUpdatedAt) {

    public static MaintenanceRequestInfo of(
            Long requestId,
            Long propertyId,
            ExternalMaintenanceCategory category,
            String description,
            String addressSnapshot,
            Double latitude,
            Double longitude,
            String locationDetail,
            ExternalMaintenanceTiming preferredTiming,
            List<Long> vendorIds,
            ExternalMaintenanceRequestStatus status,
            LocalDateTime submittedAt,
            LocalDateTime collectionStartedAt,
            LocalDateTime closesAt,
            LocalDateTime closedAt,
            ExternalMaintenanceCloseReason closeReason,
            LocalDateTime createdAt,
            ExternalMaintenanceProcessingStatus processingStatus,
            String processingReason,
            LocalDateTime processingUpdatedAt) {
        return new MaintenanceRequestInfo(
                requestId,
                propertyId,
                category,
                description,
                addressSnapshot,
                latitude,
                longitude,
                locationDetail,
                preferredTiming,
                vendorIds,
                status,
                submittedAt,
                collectionStartedAt,
                closesAt,
                closedAt,
                closeReason,
                createdAt,
                processingStatus,
                processingReason,
                processingUpdatedAt);
    }
}
