package com.landy.usecases.maintenance.application.dto;

import java.time.LocalDateTime;

public record MaintenancePhotoResponse(Long photoId, String contentType, long sizeBytes, LocalDateTime createdAt) {

    public static MaintenancePhotoResponse of(
            Long photoId, String contentType, long sizeBytes, LocalDateTime createdAt) {
        return new MaintenancePhotoResponse(photoId, contentType, sizeBytes, createdAt);
    }
}
