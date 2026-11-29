package com.landy.usecases.maintenance.application.dto;

import java.time.Instant;
import java.util.Map;

public record MaintenancePhotoUploadResponse(
        Long photoId, String method, String uploadUrl, Map<String, String> headers, Instant expiresAt) {

    public MaintenancePhotoUploadResponse {
        headers = Map.copyOf(headers);
    }
}
