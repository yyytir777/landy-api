package com.landy.admin.domain.vo;

import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;

import com.landy.admin.global.exception.AdminErrorCode;
import com.landy.admin.global.exception.AdminException;

/**
 * 집수리 운영 기록의 입력 검증과 시각 정규화다. 위반은 모두 422 {@code MAINTENANCE_VALIDATION_FAILED}로 응답한다.
 *
 * <p>시각은 DB timestamp 저장 정밀도인 마이크로초로 잘라 검증·멱등성 비교와 실제 저장값을 맞춘다. 사용자 경로가 같은 행을 같은
 * 정밀도로 저장하므로 이 규칙을 바꾸면 같은 입력의 재시도 판정이 달라진다.
 */
public final class AdminMaintenanceValidation {

    private AdminMaintenanceValidation() {}

    /** DB timestamp 저장 정밀도에 맞춰 검증·멱등성 비교와 실제 저장값을 일치시킨다. */
    public static LocalDateTime normalizeTime(LocalDateTime value) {
        return value == null ? null : value.truncatedTo(ChronoUnit.MICROS);
    }

    public static void require(boolean valid) {
        if (!valid) throw AdminException.of(AdminErrorCode.MAINTENANCE_VALIDATION_FAILED);
    }

    public static void length(String value, int max) {
        require(value == null || value.length() <= max);
    }

    public static void required(String value) {
        require(value != null && !value.isBlank());
    }
}
