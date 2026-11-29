package com.landy.admin.application.dto;

import java.time.LocalDateTime;

import com.landy.admin.domain.type.AdminMaintenanceCategory;
import com.landy.admin.domain.type.AdminMaintenanceProcessingStatus;
import com.landy.admin.domain.type.AdminMaintenanceRequestStatus;

public record AdminMaintenanceSummary(
        Long requestId,
        AdminMaintenanceCategory category,
        AdminMaintenanceRequestStatus status,
        LocalDateTime submittedAt,
        LocalDateTime closesAt,
        LocalDateTime createdAt,
        AdminMaintenanceCounts counts,
        Long userId,
        String landlordLabel,
        AdminMaintenanceProcessingStatus processingStatus,
        String processingReason,
        LocalDateTime processingUpdatedAt) {}
