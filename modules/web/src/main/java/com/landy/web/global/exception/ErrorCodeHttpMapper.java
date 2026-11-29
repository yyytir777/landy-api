package com.landy.web.global.exception;

import java.net.URI;
import java.util.Locale;

import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;

import com.landy.usecases.global.exception.ErrorCode;

/** 업무 오류를 기존 HTTP 상태와 RFC 9457 응답 계약으로 변환한다. */
public final class ErrorCodeHttpMapper {

    private static final String PROBLEM_BASE_URI = "/problems/";

    private ErrorCodeHttpMapper() {}

    /** 새 업무 오류를 추가하면 HTTP 상태도 명시하도록 모든 오류를 빠짐없이 매핑한다. */
    public static HttpStatus statusOf(ErrorCode errorCode) {
        return switch (errorCode) {
            case TRANSLATION_LANGUAGE_UNDETERMINED, TRANSLATION_LANGUAGE_UNSUPPORTED, TRANSLATION_CONTEXT_INVALID ->
                HttpStatus.UNPROCESSABLE_CONTENT;
            case TRANSLATION_CONTEXT_EXPIRED -> HttpStatus.GONE;
            case TRANSLATION_RATE_LIMITED -> HttpStatus.TOO_MANY_REQUESTS;
            case TRANSLATION_UNAVAILABLE -> HttpStatus.SERVICE_UNAVAILABLE;
            case USAGE_ALLOWANCE_EXHAUSTED -> HttpStatus.CONFLICT;
            case SUBSCRIPTION_VERIFICATION_UNAVAILABLE, SUBSCRIPTION_SYNC_UNAVAILABLE, SUBSCRIPTION_PROVIDER_DISABLED ->
                HttpStatus.SERVICE_UNAVAILABLE;
            case REVENUECAT_WEBHOOK_UNAUTHORIZED -> HttpStatus.UNAUTHORIZED;
            case REVENUECAT_WEBHOOK_INVALID -> HttpStatus.BAD_REQUEST;

            case INTERNAL_ERROR, TENANT_BILLING_POLICY_NOT_FOUND, FCM_FAILED -> HttpStatus.INTERNAL_SERVER_ERROR;
            case NOT_FOUND,
                    USER_NOT_FOUND,
                    TENANT_NOT_FOUND,
                    MANAGEMENT_CONTACT_NOT_FOUND,
                    ROOM_NOT_FOUND,
                    ROOM_MEMO_NOT_FOUND,
                    PROPERTY_NOT_FOUND,
                    CONTRACT_OCR_JOB_NOT_FOUND,
                    CONTRACT_OCR_DOCUMENT_NOT_FOUND,
                    CONTRACT_OCR_SOURCE_NOT_FOUND,
                    CONTRACT_OCR_STORED_DOCUMENT_NOT_FOUND,
                    MAINTENANCE_VENDOR_NOT_FOUND,
                    MAINTENANCE_REQUEST_NOT_FOUND,
                    MAINTENANCE_QUOTE_NOT_FOUND,
                    MAINTENANCE_PHOTO_NOT_FOUND,
                    PAYMENT_NOT_FOUND,
                    EXPENSE_NOT_FOUND,
                    NOTIFICATION_NOT_FOUND,
                    SMS_TEMPLATE_NOT_FOUND,
                    SMS_HISTORY_NOT_FOUND -> HttpStatus.NOT_FOUND;
            case METHOD_NOT_ALLOWED -> HttpStatus.METHOD_NOT_ALLOWED;
            case UNSUPPORTED_MEDIA_TYPE -> HttpStatus.UNSUPPORTED_MEDIA_TYPE;
            case NOT_ACCEPTABLE -> HttpStatus.NOT_ACCEPTABLE;
            case TRANSIENT_CONFLICT,
                    OAUTH_PROVIDER_UNAVAILABLE,
                    ALIMTALK_UNAVAILABLE,
                    CONTRACT_OCR_ADMISSION_CLOSED,
                    CONTRACT_OCR_STORAGE_UNAVAILABLE,
                    MAINTENANCE_STORAGE_UNAVAILABLE -> HttpStatus.SERVICE_UNAVAILABLE;
            case PATH_VARIABLE_INVALID,
                    QUERY_PARAM_INVALID,
                    REQUEST_BODY_INVALID,
                    INVALID_REQUEST,
                    PHONE_VERIFICATION_EXPIRED,
                    PHONE_VERIFICATION_INVALID -> HttpStatus.BAD_REQUEST;
            case ACCESS_TOKEN_MISSING,
                    ACCESS_TOKEN_INVALID,
                    ACCESS_TOKEN_EXPIRED,
                    REFRESH_TOKEN_EXPIRED,
                    REFRESH_TOKEN_NOT_FOUND,
                    OAUTH_AUTHENTICATION_FAILED -> HttpStatus.UNAUTHORIZED;
            case APPLE_TOKEN_REVOCATION_FAILED, SMS_SEND_FAILED -> HttpStatus.BAD_GATEWAY;
            case PHONE_ALREADY_REGISTERED,
                    TENANT_ROOM_NUMBER_DUPLICATED,
                    ALIMTALK_ALREADY_SENT,
                    ROOM_NAME_DUPLICATED,
                    ROOM_HAS_TENANTS,
                    PROPERTY_HAS_TENANTS,
                    CONTRACT_OCR_IDEMPOTENCY_CONFLICT,
                    CONTRACT_OCR_JOB_NOT_COMMITTABLE,
                    CONTRACT_OCR_DOCUMENT_NOT_RETRYABLE,
                    CONTRACT_OCR_RETRY_NOT_READY,
                    CONTRACT_OCR_DRAFT_NOT_AVAILABLE,
                    CONTRACT_OCR_DRAFT_REVISION_CONFLICT,
                    CONTRACT_OCR_DOCUMENT_NOT_DISCARDABLE,
                    CONTRACT_OCR_REGISTRATION_NOT_ALLOWED,
                    CONTRACT_OCR_STORED_DOCUMENT_DELETE_NOT_READY,
                    MAINTENANCE_STATE_CONFLICT,
                    MAINTENANCE_PHOTO_LIMIT_EXCEEDED,
                    MAINTENANCE_PHOTO_UPLOAD_PENDING,
                    PAYMENT_DUPLICATED -> HttpStatus.CONFLICT;
            case PHONE_VERIFICATION_REQUIRED,
                    TENANT_FORBIDDEN,
                    ROOM_FORBIDDEN,
                    PROPERTY_FORBIDDEN,
                    MAINTENANCE_FORBIDDEN,
                    PAYMENT_FORBIDDEN,
                    EXPENSE_FORBIDDEN,
                    NOTIFICATION_FORBIDDEN,
                    SMS_TEMPLATE_FORBIDDEN,
                    SMS_HISTORY_FORBIDDEN -> HttpStatus.FORBIDDEN;
            case TENANT_PARKING_INVALID,
                    TENANT_CONTRACT_TYPE_IMMUTABLE,
                    TENANT_CONTRACT_DATE_INVALID,
                    TENANT_BILLING_MONTH_OUTSIDE_CONTRACT,
                    TENANT_BILLING_CYCLE_TIMING_INVALID,
                    TENANT_BILLING_AMOUNT_INVALID,
                    TENANT_ONE_TIME_START_DATE_IMMUTABLE,
                    TENANT_ONE_TIME_END_DATE_REQUIRED,
                    TENANT_ONE_TIME_RENT_CHANGE_NOT_ALLOWED,
                    TENANT_BILLING_HISTORY_CONFLICT,
                    ALIMTALK_NOT_ELIGIBLE,
                    ROOM_TENANT_MISMATCH,
                    PROPERTY_LAST_UNDELETABLE,
                    CONTRACT_OCR_UPLOAD_INVALID,
                    CONTRACT_OCR_DRAFT_INVALID,
                    MAINTENANCE_VALIDATION_FAILED,
                    MAINTENANCE_PHOTO_INVALID,
                    PAYMENT_PAID_AT_IN_FUTURE,
                    PAYMENT_DATE_RANGE_INVALID,
                    PAYMENT_NOT_BILLABLE,
                    PAYMENT_ALLOCATION_INVALID,
                    RENTAL_MONTH_INVALID,
                    EXPENSE_SPENT_AT_IN_FUTURE,
                    EXPENSE_DATE_RANGE_INVALID,
                    EXPENSE_RESULT_TOO_LARGE,
                    EXPENSE_ROOM_MISMATCH,
                    EXPENSE_RECURRENCE_INVALID,
                    EXPENSE_RECURRENCE_START_IN_PAST,
                    EXPENSE_SCOPE_INVALID,
                    EXPENSE_RECURRING_LOCATION_IMMUTABLE -> HttpStatus.UNPROCESSABLE_CONTENT;
            case CONTRACT_OCR_ACTIVE_JOB_LIMIT_EXCEEDED,
                    CONTRACT_OCR_GLOBAL_CONTRACT_CAPACITY_EXCEEDED,
                    CONTRACT_OCR_COMMIT_CAPACITY_EXCEEDED -> HttpStatus.TOO_MANY_REQUESTS;
        };
    }

    /** problem type은 오류 상수 이름에서 만든다. 클라이언트가 이 URI로 오류를 구분하므로 이름을 바꾸면 계약이 바뀐다. */
    static URI problemTypeOf(ErrorCode errorCode) {
        return URI.create(
                PROBLEM_BASE_URI + errorCode.name().toLowerCase(Locale.ROOT).replace('_', '-'));
    }

    /** title은 HTTP 표준 문구, detail은 호출자가 선택한 오류 메시지를 유지한다. */
    public static ProblemDetail toProblemDetail(ErrorCode errorCode, String detail) {
        ProblemDetail problemDetail = ProblemDetail.forStatusAndDetail(statusOf(errorCode), detail);
        problemDetail.setType(problemTypeOf(errorCode));
        return problemDetail;
    }
}
