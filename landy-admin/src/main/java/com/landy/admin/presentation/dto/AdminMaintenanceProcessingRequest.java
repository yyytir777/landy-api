package com.landy.admin.presentation.dto;

import java.time.LocalDateTime;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import com.landy.admin.domain.type.AdminMaintenanceProcessingStatus;
import com.landy.admin.domain.vo.MaintenanceProcessingUpdate;

public record AdminMaintenanceProcessingRequest(
        @NotNull AdminMaintenanceProcessingStatus status,
        @Size(max = 1000) String reason,
        LocalDateTime closesAt) {

    public MaintenanceProcessingUpdate toData() {
        return new MaintenanceProcessingUpdate(status, reason, closesAt);
    }
}
