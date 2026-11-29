package com.landy.admin.application.dto;

import java.util.List;

public record AdminPropertyGeocodingResponse(
        int targetCount,
        int attemptedCount,
        int updatedCount,
        int skippedCount,
        int failedCount,
        StopReason stopReason,
        List<Failure> failures) {

    public enum StopReason {
        EXHAUSTED,
        EXTERNAL_ERROR
    }

    public record Failure(long propertyId, String reason) {}
}
