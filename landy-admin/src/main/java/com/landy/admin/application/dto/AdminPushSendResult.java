package com.landy.admin.application.dto;

/**
 * 푸시 단건 발송 결과다. 공급자(Firebase) 응답·오류 코드를 관리자 FCM 어댑터가 분류해 담는다.
 *
 * <p>분류는 사용자 경로의 발송과 같아야 한다. 운영자가 outbox 목록의 {@code errorCode}로 같은 코드 문자열을 검색하고,
 * 무효 토큰 판정이 토큰 행 삭제로 이어지기 때문이다.
 */
public record AdminPushSendResult(Status status, String messageId, String errorCode, String errorMessage) {

    public static AdminPushSendResult success(String messageId) {
        return new AdminPushSendResult(Status.SUCCESS, messageId, null, null);
    }

    public static AdminPushSendResult retryableFailure(String errorCode, String errorMessage) {
        return new AdminPushSendResult(Status.RETRYABLE_FAILURE, null, errorCode, errorMessage);
    }

    public static AdminPushSendResult permanentFailure(String errorCode, String errorMessage) {
        return new AdminPushSendResult(Status.PERMANENT_FAILURE, null, errorCode, errorMessage);
    }

    public static AdminPushSendResult invalidToken(String errorCode, String errorMessage) {
        return new AdminPushSendResult(Status.INVALID_TOKEN, null, errorCode, errorMessage);
    }

    public boolean isSuccess() {
        return status == Status.SUCCESS;
    }

    /** 토큰 무효도 재시도 불가 실패다. 발송 상태 처리는 두 경우를 구분하지 않는다. */
    public boolean isPermanentFailure() {
        return status == Status.PERMANENT_FAILURE || status == Status.INVALID_TOKEN;
    }

    /** 저장된 토큰을 지워야 하는 실패인지. 발송 상태와 별개로 토큰 정리 대상을 고른다. */
    public boolean isInvalidToken() {
        return status == Status.INVALID_TOKEN;
    }

    public enum Status {
        SUCCESS,
        RETRYABLE_FAILURE,
        PERMANENT_FAILURE,
        INVALID_TOKEN
    }
}
