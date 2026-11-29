package com.landy.admin.domain.vo;

import java.util.Objects;

/** 외부 응답 원문이나 인증키 없이 좌표 또는 안전한 실패 사유만 전달한다. */
public record AdminGeocodingResult(Double latitude, Double longitude, String failure) {

    public AdminGeocodingResult {
        if (failure == null
                && (latitude == null
                        || longitude == null
                        || !Double.isFinite(latitude)
                        || !Double.isFinite(longitude)
                        || latitude < 32
                        || latitude > 40
                        || longitude < 123
                        || longitude > 133)) {
            throw new IllegalArgumentException("국내 건물 좌표 범위를 벗어났습니다.");
        }
        if (failure != null && (latitude != null || longitude != null)) {
            throw new IllegalArgumentException("실패 결과에는 좌표를 포함할 수 없습니다.");
        }
    }

    public static AdminGeocodingResult success(double latitude, double longitude) {
        return new AdminGeocodingResult(latitude, longitude, null);
    }

    public static AdminGeocodingResult failed(String reason) {
        return new AdminGeocodingResult(null, null, Objects.requireNonNull(reason));
    }
}
