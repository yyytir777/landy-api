package com.landy.usecases.maintenance.application.dto;

import java.time.LocalDateTime;
import java.util.List;

import com.landy.usecases.maintenance.application.type.ExternalMaintenanceProcessingStatus;
import com.landy.usecases.maintenance.application.type.ExternalMaintenanceRequestStatus;

public record MaintenanceComparisonResponse(
        Long requestId,
        ExternalMaintenanceRequestStatus status,
        LocalDateTime closesAt,
        MaintenanceCounts counts,
        List<MaintenanceQuoteDetail> quotes,
        ExternalMaintenanceProcessingStatus processingStatus,
        String processingReason,
        LocalDateTime processingUpdatedAt) {}
