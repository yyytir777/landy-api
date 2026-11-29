package com.landy.admin.presentation.dto;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;

import com.landy.admin.domain.vo.MaintenanceQuoteCorrectionData;

public record AdminMaintenanceCorrectionRequest(
        @NotNull @PositiveOrZero Integer expectedRevision,
        @NotBlank @Size(max = 1000) String reason,
        @NotNull @Valid AdminMaintenanceResponseRequest response) {

    public MaintenanceQuoteCorrectionData toData() {
        return new MaintenanceQuoteCorrectionData(expectedRevision, reason, response.toData());
    }
}
