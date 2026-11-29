package com.landy.admin.global.exception;

import lombok.Getter;

/** 관리자 전용 업무 실패다. {@code BusinessException}과 같은 생성 방식을 유지해 detail·원인 보존 규칙이 같다. */
@Getter
public class AdminException extends RuntimeException {

    private final AdminErrorCode errorCode;

    private AdminException(AdminErrorCode errorCode, String message, Throwable cause) {
        super(message, cause);
        this.errorCode = errorCode;
    }

    public static AdminException of(AdminErrorCode errorCode) {
        return new AdminException(errorCode, errorCode.getMessage(), null);
    }

    /** 응답 detail을 기본 메시지 대신 호출자가 고른 문구로 바꾼다. */
    public static AdminException of(AdminErrorCode errorCode, String message) {
        return new AdminException(errorCode, message, null);
    }

    /** 응답에는 기본 메시지를 쓰고 원인은 로그 추적용으로만 보존한다. */
    public static AdminException of(AdminErrorCode errorCode, Throwable cause) {
        return new AdminException(errorCode, errorCode.getMessage(), cause);
    }
}
