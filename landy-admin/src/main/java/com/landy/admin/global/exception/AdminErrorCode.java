package com.landy.admin.global.exception;

import lombok.Getter;
import lombok.RequiredArgsConstructor;

/**
 * 관리자 API와 landy-admin이 제공하는 계약서 OCR 내부 경로가 내는 업무 오류다.
 *
 * <p>관리자 전용 오류와 함께, 지금 관리자 경로가 공용 {@code ErrorCode}로 내는 실패도 같은 상수 이름·기본 메시지로 복제해
 * 소유한다. problem type이 상수 이름에서 나오므로 이름·메시지·HTTP 상태를 공용 오류와 다르게 두면 관리자 HTTP 계약이 바뀐다.
 * 공용 오류와의 일치는 web의 오류 fixture와 대조하는 테스트가 지킨다. 오류 식별자와 기본 메시지만 소유하고 HTTP 상태는
 * {@link AdminErrorCodeHttpMapper}가 기존 계약 그대로 매핑한다. 선택 OCR 업무의 {@code CONTRACT_OCR_*} 오류는 contract-ocr의
 * {@code ContractOcrErrorCode}가 소유한다.
 */
@Getter
@RequiredArgsConstructor
public enum AdminErrorCode {

    // 구독 혜택
    SUBSCRIPTION_VERIFICATION_UNAVAILABLE("구독 혜택을 확인할 수 없습니다. 잠시 후 다시 시도해주세요."),
    SUBSCRIPTION_IDEMPOTENCY_CONFLICT("같은 멱등 키에 다른 구독 요청이 사용되었습니다."),
    SUBSCRIPTION_GRANT_NOT_FOUND("구독 혜택 부여 이력을 찾을 수 없습니다."),
    SUBSCRIPTION_GRANT_INVALID("구독 혜택 부여 값이 올바르지 않습니다."),
    SUBSCRIPTION_ENVIRONMENT_NOT_ALLOWED("이 계정에 허용되지 않은 구독 환경입니다."),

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
    APPLE_TOKEN_REVOCATION_FAILED("Apple 계정 연결 해제에 실패했습니다."),
    PHONE_VERIFICATION_REQUIRED("전화번호 인증이 필요합니다."),

    // 유저
    USER_NOT_FOUND("유저를 찾을 수 없습니다."),

    // 임차인
    TENANT_NOT_FOUND("임차인을 찾을 수 없습니다."),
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

    // 알림톡
    ALIMTALK_UNAVAILABLE("알림톡 발송이 설정되지 않았습니다."),
    ALIMTALK_TEMPLATE_NOT_FOUND("알림톡 템플릿 설정을 찾을 수 없습니다."),
    ALIMTALK_TEMPLATE_VARIABLE_MISSING("승인 템플릿이 요구하는 변수값이 비어 있습니다."),
    ALIMTALK_NOT_FOUND("알림톡 발송 이력을 찾을 수 없습니다."),
    ALIMTALK_NOT_PENDING("결과를 기다리는 중인 알림톡만 종결할 수 있습니다."),

    // 호실
    ROOM_NOT_FOUND("호실을 찾을 수 없습니다."),
    ROOM_FORBIDDEN("호실에 접근할 권한이 없습니다."),
    ROOM_NAME_DUPLICATED("이미 등록된 호실 이름입니다."),
    ROOM_HAS_TENANTS("임차인이 있는 호실은 삭제할 수 없습니다."),

    // 건물
    GEOCODING_UNAVAILABLE("좌표 조회가 설정되지 않았습니다."),
    PROPERTY_NOT_FOUND("건물을 찾을 수 없습니다."),
    PROPERTY_FORBIDDEN("건물에 접근할 권한이 없습니다."),
    PROPERTY_HAS_TENANTS("임차인이 있는 건물은 삭제할 수 없습니다."),
    PROPERTY_LAST_UNDELETABLE("마지막 남은 건물은 삭제할 수 없습니다."),

    // 계약서 OCR
    CONTRACT_OCR_CALLBACK_UNAUTHORIZED("계약서 분석 callback 인증에 실패했습니다."),
    CONTRACT_OCR_MANUAL_COMPLETION_NOT_ALLOWED("현재 상태에서는 수동 분석 완료를 처리할 수 없습니다."),

    // 청소·집수리 견적
    MAINTENANCE_REQUEST_NOT_FOUND("유지보수 요청을 찾을 수 없습니다."),
    MAINTENANCE_QUOTE_NOT_FOUND("견적을 찾을 수 없습니다."),
    MAINTENANCE_FORBIDDEN("유지보수 요청에 접근할 권한이 없습니다."),
    MAINTENANCE_STATE_CONFLICT("현재 상태에서는 요청을 처리할 수 없습니다."),
    MAINTENANCE_VALIDATION_FAILED("유지보수 요청 값이 올바르지 않습니다."),
    MAINTENANCE_PHOTO_NOT_FOUND("요청 사진을 찾을 수 없습니다."),
    MAINTENANCE_STORAGE_UNAVAILABLE("사진 저장소를 일시적으로 사용할 수 없습니다."),

    // 납부 내역
    PAYMENT_NOT_FOUND("납부 내역을 찾을 수 없습니다."),
    PAYMENT_DUPLICATED("이미 등록된 납부 내역입니다."),
    PAYMENT_DATE_RANGE_INVALID("조회 종료월은 시작월보다 빠를 수 없습니다."),
    PAYMENT_NOT_BILLABLE("선택한 월에는 청구되는 금액이 없습니다."),

    // 어드민
    ADMIN_FORBIDDEN("관리자 권한이 필요합니다."),
    ADMIN_CANNOT_DELETE_SELF("자기 자신을 삭제할 수 없습니다."),
    ADMIN_CANNOT_DEMOTE_SELF("자기 자신의 권한을 강등할 수 없습니다."),
    ADMIN_CANNOT_IMPERSONATE_ADMIN("다른 관리자 계정의 토큰은 발급할 수 없습니다."),

    // FCM
    FCM_FAILED("FCM 메시지 발송에 실패했습니다."),
    FCM_TOPIC_SUBSCRIPTION_FAILED("FCM 토픽 구독 상태 변경에 실패했습니다."),
    FCM_TOKEN_NOT_FOUND("FCM 토큰을 찾을 수 없습니다."),

    // 아웃박스
    OUTBOX_NOT_FOUND("아웃박스 이벤트를 찾을 수 없습니다."),
    OUTBOX_NOT_REQUEUEABLE("재시도할 수 없는 상태의 아웃박스 이벤트입니다."),

    // 릴리즈 정책
    RELEASE_POLICY_NOT_FOUND("릴리즈 정책을 찾을 수 없습니다."),
    RELEASE_POLICY_INVALID("릴리즈 정책 값이 올바르지 않습니다."),

    // 배치 운영
    BATCH_EXECUTION_NOT_FOUND("Batch 실행 이력을 찾을 수 없습니다."),
    BATCH_SCHEDULE_NOT_FOUND("Batch 스케줄을 찾을 수 없습니다."),
    BATCH_CRON_INVALID("cron 표현식이 올바르지 않습니다.");

    private final String message;
}
