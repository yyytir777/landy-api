package com.landy.usecases.maintenance.application.dto;

import java.time.Instant;

public record MaintenancePhotoViewResponse(String url, Instant expiresAt) {}
