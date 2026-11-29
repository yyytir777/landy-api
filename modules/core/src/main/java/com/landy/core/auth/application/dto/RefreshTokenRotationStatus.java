package com.landy.core.auth.application.dto;

/** refresh 회전 결과. 후속 토큰 발급 응답에서 기존 오류 계약을 유지한다. */
public enum RefreshTokenRotationStatus {
    ROTATED,
    NOT_FOUND,
    USER_NOT_FOUND
}
