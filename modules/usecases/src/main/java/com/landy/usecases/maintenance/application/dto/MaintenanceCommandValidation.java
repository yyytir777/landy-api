package com.landy.usecases.maintenance.application.dto;

import com.landy.usecases.global.exception.BusinessException;
import com.landy.usecases.global.exception.ErrorCode;

/** HTTP 변환 시점의 초안 입력 오류를 검사한다. 제출 자격과 상태 전이는 도메인이 검증한다. */
final class MaintenanceCommandValidation {

    private MaintenanceCommandValidation() {}

    /** 입력 값 계약 위반을 기존 집수리 422 오류로 통일한다. */
    static void require(boolean valid) {
        if (!valid) throw BusinessException.of(ErrorCode.MAINTENANCE_VALIDATION_FAILED);
    }

    /** 선택 문자열의 최대 길이는 null을 허용한 채 검사한다. */
    static void length(String value, int max) {
        require(value == null || value.length() <= max);
    }

    /** 좌표 쌍의 동시 입력과 유한한 위경도 범위를 검사한다. */
    static void coordinates(Double latitude, Double longitude) {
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
