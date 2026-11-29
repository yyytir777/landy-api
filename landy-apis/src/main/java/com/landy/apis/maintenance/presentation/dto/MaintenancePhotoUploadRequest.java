package com.landy.apis.maintenance.presentation.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;

import com.landy.usecases.maintenance.application.dto.MaintenancePhotoUploadCommand;

public record MaintenancePhotoUploadRequest(
        @NotBlank String contentType, @NotNull Long sizeBytes) {

    public MaintenancePhotoUploadCommand toCommand() {
        return new MaintenancePhotoUploadCommand(contentType, sizeBytes);
    }
}
