package com.landy.admin.global.exception;

import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;

import com.landy.contractocr.global.exception.ContractOcrErrorCode;

/**
 * 관리자 오류와 계약서 OCR 오류를 공용 오류와 같은 HTTP 상태와 RFC 9457 응답 계약으로 변환한다.
 *
 * <p>공용 오류에서 복제한 코드는 사용자 API의 같은 이름 오류와 상태가 같아야 한다. problem 생성 규칙은
 * {@link AdminProblemDetails}가 소유한다. 계약서 OCR 오류는 HTTP를 모르는 contract-ocr가 소유하고, 그 경로를 제공하는
 * landy-admin이 상태를 매핑한다.
 */
public final class AdminErrorCodeHttpMapper {

    private AdminErrorCodeHttpMapper() {}

    /** 새 관리자 오류를 추가하면 HTTP 상태도 명시하도록 모든 오류를 빠짐없이 매핑한다. */
    public static HttpStatus statusOf(AdminErrorCode errorCode) {
        return switch (errorCode) {
            case SUBSCRIPTION_VERIFICATION_UNAVAILABLE -> HttpStatus.SERVICE_UNAVAILABLE;
            case SUBSCRIPTION_IDEMPOTENCY_CONFLICT -> HttpStatus.CONFLICT;
            case SUBSCRIPTION_GRANT_NOT_FOUND -> HttpStatus.NOT_FOUND;
            case SUBSCRIPTION_GRANT_INVALID, SUBSCRIPTION_ENVIRONMENT_NOT_ALLOWED -> HttpStatus.UNPROCESSABLE_CONTENT;

            case INTERNAL_ERROR, TENANT_BILLING_POLICY_NOT_FOUND, FCM_FAILED -> HttpStatus.INTERNAL_SERVER_ERROR;
            case NOT_FOUND,
                    USER_NOT_FOUND,
                    TENANT_NOT_FOUND,
                    ROOM_NOT_FOUND,
                    PROPERTY_NOT_FOUND,
                    MAINTENANCE_REQUEST_NOT_FOUND,
                    MAINTENANCE_QUOTE_NOT_FOUND,
                    MAINTENANCE_PHOTO_NOT_FOUND,
                    PAYMENT_NOT_FOUND,
                    ALIMTALK_TEMPLATE_NOT_FOUND,
                    ALIMTALK_NOT_FOUND,
                    FCM_TOKEN_NOT_FOUND,
                    OUTBOX_NOT_FOUND,
                    RELEASE_POLICY_NOT_FOUND,
                    BATCH_EXECUTION_NOT_FOUND,
                    BATCH_SCHEDULE_NOT_FOUND -> HttpStatus.NOT_FOUND;
            case METHOD_NOT_ALLOWED -> HttpStatus.METHOD_NOT_ALLOWED;
            case UNSUPPORTED_MEDIA_TYPE -> HttpStatus.UNSUPPORTED_MEDIA_TYPE;
            case NOT_ACCEPTABLE -> HttpStatus.NOT_ACCEPTABLE;
            case TRANSIENT_CONFLICT, ALIMTALK_UNAVAILABLE, MAINTENANCE_STORAGE_UNAVAILABLE, GEOCODING_UNAVAILABLE ->
                HttpStatus.SERVICE_UNAVAILABLE;
            case PATH_VARIABLE_INVALID, QUERY_PARAM_INVALID, REQUEST_BODY_INVALID, INVALID_REQUEST ->
                HttpStatus.BAD_REQUEST;
            case ACCESS_TOKEN_MISSING, ACCESS_TOKEN_INVALID, ACCESS_TOKEN_EXPIRED, CONTRACT_OCR_CALLBACK_UNAUTHORIZED ->
                HttpStatus.UNAUTHORIZED;
            case APPLE_TOKEN_REVOCATION_FAILED, FCM_TOPIC_SUBSCRIPTION_FAILED -> HttpStatus.BAD_GATEWAY;
            case TENANT_ROOM_NUMBER_DUPLICATED,
                    ROOM_NAME_DUPLICATED,
                    ROOM_HAS_TENANTS,
                    PROPERTY_HAS_TENANTS,
                    MAINTENANCE_STATE_CONFLICT,
                    PAYMENT_DUPLICATED,
                    ALIMTALK_NOT_PENDING,
                    CONTRACT_OCR_MANUAL_COMPLETION_NOT_ALLOWED,
                    OUTBOX_NOT_REQUEUEABLE -> HttpStatus.CONFLICT;
            case PHONE_VERIFICATION_REQUIRED,
                    TENANT_FORBIDDEN,
                    ROOM_FORBIDDEN,
                    PROPERTY_FORBIDDEN,
                    MAINTENANCE_FORBIDDEN,
                    ADMIN_FORBIDDEN -> HttpStatus.FORBIDDEN;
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
                    PROPERTY_LAST_UNDELETABLE,
                    MAINTENANCE_VALIDATION_FAILED,
                    PAYMENT_DATE_RANGE_INVALID,
                    PAYMENT_NOT_BILLABLE,
                    ALIMTALK_TEMPLATE_VARIABLE_MISSING,
                    ADMIN_CANNOT_DELETE_SELF,
                    ADMIN_CANNOT_DEMOTE_SELF,
                    ADMIN_CANNOT_IMPERSONATE_ADMIN,
                    RELEASE_POLICY_INVALID,
                    BATCH_CRON_INVALID -> HttpStatus.UNPROCESSABLE_CONTENT;
        };
    }

    /** 새 계약서 OCR 오류를 추가하면 HTTP 상태도 명시하도록 모든 오류를 빠짐없이 매핑한다. */
    public static HttpStatus statusOf(ContractOcrErrorCode errorCode) {
        return switch (errorCode) {
            case CONTRACT_OCR_JOB_NOT_FOUND,
                    CONTRACT_OCR_DOCUMENT_NOT_FOUND,
                    CONTRACT_OCR_SOURCE_NOT_FOUND,
                    CONTRACT_OCR_STORED_DOCUMENT_NOT_FOUND -> HttpStatus.NOT_FOUND;
            case CONTRACT_OCR_ADMISSION_CLOSED, CONTRACT_OCR_STORAGE_UNAVAILABLE, CONTRACT_OCR_ANALYSIS_DISABLED ->
                HttpStatus.SERVICE_UNAVAILABLE;
            case CONTRACT_OCR_GLOBAL_CONTRACT_CAPACITY_EXCEEDED -> HttpStatus.TOO_MANY_REQUESTS;
            case CONTRACT_OCR_JOB_NOT_COMMITTABLE,
                    CONTRACT_OCR_IDEMPOTENCY_CONFLICT,
                    CONTRACT_OCR_DOCUMENT_NOT_RETRYABLE,
                    CONTRACT_OCR_RETRY_NOT_READY,
                    CONTRACT_OCR_DRAFT_NOT_AVAILABLE,
                    CONTRACT_OCR_DRAFT_REVISION_CONFLICT,
                    CONTRACT_OCR_REGISTRATION_NOT_ALLOWED,
                    CONTRACT_OCR_ANALYSIS_NOT_ALLOWED -> HttpStatus.CONFLICT;
            case CONTRACT_OCR_DRAFT_INVALID, CONTRACT_OCR_ARTIFACT_INVALID -> HttpStatus.UNPROCESSABLE_CONTENT;
        };
    }

    /** title은 HTTP 표준 문구, detail은 호출자가 선택한 오류 메시지를 유지한다. */
    public static ProblemDetail toProblemDetail(AdminErrorCode errorCode, String detail) {
        return AdminProblemDetails.toProblemDetail(statusOf(errorCode), errorCode, detail);
    }

    public static ProblemDetail toProblemDetail(ContractOcrErrorCode errorCode, String detail) {
        return AdminProblemDetails.toProblemDetail(statusOf(errorCode), errorCode, detail);
    }
}
