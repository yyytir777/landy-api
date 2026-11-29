package com.landy.usecases.global.exception;

import lombok.Getter;
import lombok.RequiredArgsConstructor;

/**
 * 사용자 API 경로가 던지는 공개 업무 오류다. 관리자·배치가 같은 실패를 낼 때도 이 오류를 함께 쓴다.
 *
 * <p>관리자 API나 선택 OCR에서만 쓰는 오류는 landy-admin의 {@code AdminErrorCode}와 contract-ocr의
 * {@code ContractOcrErrorCode}가 소유한다.
 */
@Getter
@RequiredArgsConstructor
public enum ErrorCode {
    USAGE_ALLOWANCE_EXHAUSTED("무료 이용 횟수가 부족합니다."),

    // 구독 혜택
    SUBSCRIPTION_VERIFICATION_UNAVAILABLE("구독 혜택을 확인할 수 없습니다. 잠시 후 다시 시도해주세요."),
    SUBSCRIPTION_SYNC_UNAVAILABLE("스토어 구독 상태를 확인할 수 없습니다. 잠시 후 다시 시도해주세요."),
    SUBSCRIPTION_PROVIDER_DISABLED("스토어 구독 연동이 활성화되지 않았습니다."),
    REVENUECAT_WEBHOOK_UNAUTHORIZED("구독 웹훅 인증에 실패했습니다."),
    REVENUECAT_WEBHOOK_INVALID("구독 웹훅 요청이 올바르지 않습니다."),

    // 공통
    INTERNAL_ERROR("서버 내부에 오류가 발생했습니다"),
    NOT_FOUND("요청한 리소스를 찾을 수 없습니다"),
    METHOD_NOT_ALLOWED("지원하지 않는 HTTP 메서드입니다"),
    UNSUPPORTED_MEDIA_TYPE("지원하지 않는 요청 본문 형식입니다."),
    NOT_ACCEPTABLE("요청한 응답 형식을 제공할 수 없습니다."),
    TRANSIENT_CONFLICT("일시적인 처리 충돌이 발생했습니다. 잠시 후 다시 시도해주세요."),

    // 요청 오류
    PATH_VARIABLE_INVALID("경로 변수 값이 올바르지 않습니다."),
    QUERY_PARAM_INVALID("쿼리 파라미터 값이 올바르지 않습니다."),
    REQUEST_BODY_INVALID("요청 본문이 올바르지 않습니다."),
    INVALID_REQUEST("요청이 올바르지 않습니다."),

    // 인증
    ACCESS_TOKEN_MISSING("Access 토큰이 필요합니다."),
    ACCESS_TOKEN_INVALID("유효하지 않은 Access 토큰입니다."),
    ACCESS_TOKEN_EXPIRED("Access 토큰이 만료되었습니다."),
    REFRESH_TOKEN_EXPIRED("Refresh 토큰이 만료되었습니다."),
    REFRESH_TOKEN_NOT_FOUND("유효하지 않은 Refresh 토큰입니다."),
    OAUTH_AUTHENTICATION_FAILED("OAuth 인증에 실패했습니다"),
    OAUTH_PROVIDER_UNAVAILABLE("OAuth 제공자를 일시적으로 사용할 수 없습니다."),
    APPLE_TOKEN_REVOCATION_FAILED("Apple 계정 연결 해제에 실패했습니다."),
    PHONE_ALREADY_REGISTERED("이미 가입된 번호입니다."),
    PHONE_VERIFICATION_REQUIRED("전화번호 인증이 필요합니다."),
    PHONE_VERIFICATION_EXPIRED("인증번호가 만료되었습니다."),
    PHONE_VERIFICATION_INVALID("인증번호가 올바르지 않습니다."),
    SMS_SEND_FAILED("SMS 발송에 실패했습니다."),

    // 세입자 메시지 번역
    TRANSLATION_LANGUAGE_UNDETERMINED("답장할 언어를 확인하기 어려워요. 세입자가 보낸 문장을 조금 더 붙여넣어 주세요."),
    TRANSLATION_LANGUAGE_UNSUPPORTED("이 메시지의 언어는 아직 번역할 수 없어요."),
    TRANSLATION_CONTEXT_INVALID("메시지를 다시 해석해 주세요."),
    TRANSLATION_CONTEXT_EXPIRED("해석한 지 시간이 지났어요. 같은 메시지를 다시 해석해 주세요."),
    TRANSLATION_RATE_LIMITED("번역 요청이 많습니다. 잠시 후 다시 시도해 주세요."),
    TRANSLATION_UNAVAILABLE("번역 서비스를 잠시 사용할 수 없습니다. 잠시 후 다시 시도해 주세요."),

    // 유저
    USER_NOT_FOUND("유저를 찾을 수 없습니다."),

    // 임차인
    TENANT_NOT_FOUND("임차인을 찾을 수 없습니다."),
    MANAGEMENT_CONTACT_NOT_FOUND("관리 연락처를 찾을 수 없습니다."),
    TENANT_FORBIDDEN("임차인에 접근할 권한이 없습니다."),
    TENANT_PARKING_INVALID("주차 이용 여부, 차량번호 또는 호실 입력이 올바르지 않습니다."),
    TENANT_CONTRACT_TYPE_IMMUTABLE("등록한 계약 유형은 변경할 수 없습니다."),
    TENANT_ROOM_NUMBER_DUPLICATED("이미 등록된 호실입니다."),
    TENANT_CONTRACT_DATE_INVALID("계약 종료일은 시작일보다 빠를 수 없습니다."),
    TENANT_BILLING_MONTH_OUTSIDE_CONTRACT("선택한 월이 계약 기간에 포함되지 않습니다."),
    TENANT_BILLING_CYCLE_TIMING_INVALID("기간 일시납은 선불만 지원합니다."),
    TENANT_BILLING_AMOUNT_INVALID("임대료와 관리비는 각각 0원 이상이며 합계가 1,000억 원 이하여야 합니다."),
    TENANT_ONE_TIME_START_DATE_IMMUTABLE("기간 일시납 계약의 시작일은 수정할 수 없습니다."),
    TENANT_ONE_TIME_END_DATE_REQUIRED("기간 일시납 계약은 종료일이 필요합니다."),
    TENANT_ONE_TIME_RENT_CHANGE_NOT_ALLOWED("확정된 기간 일시납 임대료는 변경할 수 없습니다."),
    TENANT_BILLING_HISTORY_CONFLICT("계약 기간 변경으로 확정된 청구 또는 납부 회차를 없앨 수 없습니다."),
    TENANT_BILLING_POLICY_NOT_FOUND("청구 조건을 찾을 수 없습니다."),

    // 알림톡 (세입자 대상 카카오 알림톡 발송)
    ALIMTALK_NOT_ELIGIBLE("지금은 이 임차인에게 알림톡을 보낼 수 없습니다."),
    ALIMTALK_ALREADY_SENT("오늘은 이미 미납 고지서를 보냈습니다."),
    ALIMTALK_UNAVAILABLE("알림톡 발송이 설정되지 않았습니다."),

    // 호실
    ROOM_NOT_FOUND("호실을 찾을 수 없습니다."),
    ROOM_FORBIDDEN("호실에 접근할 권한이 없습니다."),
    ROOM_NAME_DUPLICATED("이미 등록된 호실 이름입니다."),
    ROOM_HAS_TENANTS("임차인이 있는 호실은 삭제할 수 없습니다."),
    ROOM_TENANT_MISMATCH("해당 호실의 임차인이 아닙니다."),
    ROOM_MEMO_NOT_FOUND("호실 메모를 찾을 수 없습니다."),

    // 건물
    PROPERTY_NOT_FOUND("건물을 찾을 수 없습니다."),
    PROPERTY_FORBIDDEN("건물에 접근할 권한이 없습니다."),
    PROPERTY_HAS_TENANTS("임차인이 있는 건물은 삭제할 수 없습니다."),
    PROPERTY_LAST_UNDELETABLE("마지막 남은 건물은 삭제할 수 없습니다."),

    // 계약서 OCR
    CONTRACT_OCR_JOB_NOT_FOUND("계약서 분석 작업을 찾을 수 없습니다."),
    CONTRACT_OCR_DOCUMENT_NOT_FOUND("계약서 분석 대상을 찾을 수 없습니다."),
    CONTRACT_OCR_SOURCE_NOT_FOUND("계약서 원본을 찾을 수 없습니다."),
    CONTRACT_OCR_ADMISSION_CLOSED("계약서 분석 접수가 일시 중단되었습니다."),
    CONTRACT_OCR_ACTIVE_JOB_LIMIT_EXCEEDED("진행 중인 계약서 분석 작업이 있습니다."),
    CONTRACT_OCR_GLOBAL_CONTRACT_CAPACITY_EXCEEDED("계약서 분석 대기 용량이 가득 찼습니다."),
    CONTRACT_OCR_COMMIT_CAPACITY_EXCEEDED("계약서 업로드 확인 요청이 많습니다."),
    CONTRACT_OCR_IDEMPOTENCY_CONFLICT("같은 요청 키에 다른 계약서 분석 요청이 사용되었습니다."),
    CONTRACT_OCR_UPLOAD_INVALID("업로드한 계약서 원본을 확인할 수 없습니다."),
    CONTRACT_OCR_JOB_NOT_COMMITTABLE("현재 상태에서는 계약서 분석을 시작할 수 없습니다."),
    CONTRACT_OCR_DOCUMENT_NOT_RETRYABLE("현재 상태에서는 계약서 분석을 재시도할 수 없습니다."),
    CONTRACT_OCR_RETRY_NOT_READY("계약서 분석을 아직 재시도할 수 없습니다."),
    CONTRACT_OCR_STORAGE_UNAVAILABLE("계약서 분석 저장소를 일시적으로 사용할 수 없습니다."),
    CONTRACT_OCR_STORED_DOCUMENT_NOT_FOUND("보관된 계약서를 찾을 수 없습니다."),
    CONTRACT_OCR_DRAFT_NOT_AVAILABLE("현재 상태에서는 계약서 초안을 조회하거나 수정할 수 없습니다."),
    CONTRACT_OCR_DRAFT_REVISION_CONFLICT("계약서 초안 revision이 충돌했습니다."),
    CONTRACT_OCR_DRAFT_INVALID("계약서 초안 값이 올바르지 않습니다."),
    CONTRACT_OCR_DOCUMENT_NOT_DISCARDABLE("현재 상태에서는 계약서를 제외할 수 없습니다."),
    CONTRACT_OCR_REGISTRATION_NOT_ALLOWED("현재 상태에서는 계약서로 임차인을 등록할 수 없습니다."),
    CONTRACT_OCR_STORED_DOCUMENT_DELETE_NOT_READY("계약서 등록 작업이 끝난 뒤 삭제할 수 있습니다."),

    // 청소·집수리 견적
    MAINTENANCE_VENDOR_NOT_FOUND("업체를 찾을 수 없습니다."),
    MAINTENANCE_REQUEST_NOT_FOUND("유지보수 요청을 찾을 수 없습니다."),
    MAINTENANCE_QUOTE_NOT_FOUND("견적을 찾을 수 없습니다."),
    MAINTENANCE_FORBIDDEN("유지보수 요청에 접근할 권한이 없습니다."),
    MAINTENANCE_STATE_CONFLICT("현재 상태에서는 요청을 처리할 수 없습니다."),
    MAINTENANCE_VALIDATION_FAILED("유지보수 요청 값이 올바르지 않습니다."),
    MAINTENANCE_PHOTO_NOT_FOUND("요청 사진을 찾을 수 없습니다."),
    MAINTENANCE_PHOTO_INVALID("요청 사진을 확인할 수 없습니다."),
    MAINTENANCE_PHOTO_LIMIT_EXCEEDED("요청 사진 개수 제한을 초과했습니다."),
    MAINTENANCE_PHOTO_UPLOAD_PENDING("사진 업로드가 완료되지 않았습니다."),
    MAINTENANCE_STORAGE_UNAVAILABLE("사진 저장소를 일시적으로 사용할 수 없습니다."),

    // 납부 내역
    PAYMENT_NOT_FOUND("납부 내역을 찾을 수 없습니다."),
    PAYMENT_FORBIDDEN("해당 납부 내역에 대한 접근 권한이 없습니다."),
    PAYMENT_DUPLICATED("이미 등록된 납부 내역입니다."),
    PAYMENT_PAID_AT_IN_FUTURE("납부일은 미래 날짜일 수 없습니다."),
    PAYMENT_DATE_RANGE_INVALID("조회 종료월은 시작월보다 빠를 수 없습니다."),
    PAYMENT_NOT_BILLABLE("선택한 월에는 청구되는 금액이 없습니다."),
    PAYMENT_ALLOCATION_INVALID("임대료·관리비 배분이 납부 정보와 일치하지 않습니다."),

    // 임대 수익·지출
    RENTAL_MONTH_INVALID("조회 월은 이번 달까지 지정할 수 있습니다."),
    EXPENSE_NOT_FOUND("지출 내역을 찾을 수 없습니다."),
    EXPENSE_FORBIDDEN("해당 지출 내역에 대한 접근 권한이 없습니다."),
    EXPENSE_SPENT_AT_IN_FUTURE("지출일은 미래 날짜일 수 없습니다."),
    EXPENSE_DATE_RANGE_INVALID("조회 시작일은 종료일 이하여야 하고, 조회 기간은 최대 366일입니다."),
    EXPENSE_RESULT_TOO_LARGE("조회 결과가 너무 많습니다. 기간을 좁혀서 다시 조회해 주세요."),
    EXPENSE_ROOM_MISMATCH("지출의 호실은 선택한 건물에 속해야 합니다."),
    EXPENSE_RECURRENCE_INVALID("반복 주기 또는 종료일이 올바르지 않습니다."),
    EXPENSE_RECURRENCE_START_IN_PAST("정기 지출의 첫 발생일은 오늘 또는 미래여야 합니다."),
    EXPENSE_SCOPE_INVALID("지출 유형과 적용 범위가 올바르지 않습니다."),
    EXPENSE_RECURRING_LOCATION_IMMUTABLE("정기 지출의 건물·호실과 개별 회차 날짜는 변경할 수 없습니다."),

    // 알림
    NOTIFICATION_NOT_FOUND("알림을 찾을 수 없습니다."),
    NOTIFICATION_FORBIDDEN("알림에 접근할 권한이 없습니다."),

    // 문자 (임차인 단체 문자: 템플릿·발송 이력)
    SMS_TEMPLATE_NOT_FOUND("문자 템플릿을 찾을 수 없습니다."),
    SMS_TEMPLATE_FORBIDDEN("문자 템플릿에 접근할 권한이 없습니다."),
    SMS_HISTORY_NOT_FOUND("문자 발송 이력을 찾을 수 없습니다."),
    SMS_HISTORY_FORBIDDEN("문자 발송 이력에 접근할 권한이 없습니다."),

    // FCM
    FCM_FAILED("FCM 메시지 발송에 실패했습니다.");

    private final String message;
}
