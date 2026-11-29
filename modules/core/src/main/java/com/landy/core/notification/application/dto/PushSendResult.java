package com.landy.core.notification.application.dto;

/**
 * 푸시 단건 발송 결과. 벤더(Firebase) 응답·에러 코드를 어댑터가 분류해 담는다.
 * 재시도 가능 여부 판단은 이 결과만 보고 하며, 호출자는 벤더 타입을 알 필요가 없다.
 */
public record PushSendResult(Status status, String messageId, String errorCode, String errorMessage) {

    public static PushSendResult success(String messageId) {
        return new PushSendResult(Status.SUCCESS, messageId, null, null);
    }

    public static PushSendResult retryableFailure(String errorCode, String errorMessage) {
        return new PushSendResult(Status.RETRYABLE_FAILURE, null, errorCode, errorMessage);
    }

    public static PushSendResult permanentFailure(String errorCode, String errorMessage) {
        return new PushSendResult(Status.PERMANENT_FAILURE, null, errorCode, errorMessage);
    }

    public static PushSendResult invalidToken(String errorCode, String errorMessage) {
        return new PushSendResult(Status.INVALID_TOKEN, null, errorCode, errorMessage);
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
