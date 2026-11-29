package com.landy.core.maintenance.domain.vo;

import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;

import com.landy.usecases.global.exception.BusinessException;
import com.landy.usecases.global.exception.ErrorCode;

public final class MaintenanceValidation {

    private MaintenanceValidation() {}

    /** DB timestamp 저장 정밀도에 맞춰 검증·멱등성 비교와 실제 저장값을 일치시킨다. */
    public static LocalDateTime normalizeTime(LocalDateTime value) {
        return value == null ? null : value.truncatedTo(ChronoUnit.MICROS);
    }

    public static void require(boolean valid) {
        if (!valid) throw BusinessException.of(ErrorCode.MAINTENANCE_VALIDATION_FAILED);
    }

    public static void length(String value, int max) {
        require(value == null || value.length() <= max);
    }

    public static void required(String value) {
        require(value != null && !value.isBlank());
    }

    public static void coordinates(Double latitude, Double longitude) {
        require((latitude == null) == (longitude == null));
        if (latitude != null)
            require(Double.isFinite(latitude)
                    && Double.isFinite(longitude)
                    && latitude >= -90
                    && latitude <= 90
                    && longitude >= -180
                    && longitude <= 180);
    }
}
