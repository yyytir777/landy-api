package com.landy.core.user.domain.type;

import java.util.Arrays;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * 회원 탈퇴 시 사용자 소유 테이블별 처리 정책이다.
 */
public enum UserDataRetentionPolicy {
    USERS("users", true, Action.SOFT_DELETE),
    // 계정별 최초 지급과 늦은 결과의 멱등 정산 근거를 보존한다. 이름·번호·본문은 저장하지 않는다.
    USAGE_ALLOWANCES("usage_allowances", true, Action.PRESERVE),
    USAGE_RESERVATIONS("usage_reservations", true, Action.PRESERVE),
    // 탈퇴한 계정의 호출도 전체 24시간 한도와 진행 중 호출 수에 포함한다. 만료된 표식은 다음 번역 승인 시 정리한다.
    TRANSLATION_PROVIDER_CALL("translation_provider_call", true, Action.PRESERVE),
    SUBSCRIPTION_GRANTS("subscription_grants", true, Action.SOFT_DELETE),
    STORE_SUBSCRIPTIONS("store_subscriptions", true, Action.SOFT_DELETE),
    SUBSCRIPTION_SYNC_REQUESTS("subscription_sync_requests", true, Action.SOFT_DELETE),
    SUBSCRIPTION_SYNC_RECEIPTS("subscription_sync_receipts", true, Action.SOFT_DELETE),
    REVENUECAT_WEBHOOK_EVENTS("revenuecat_webhook_events", false, Action.PRESERVE),
    SUBSCRIPTION_OWNERSHIP_OPERATIONS("subscription_ownership_operations", false, Action.PRESERVE),
    REFRESH_TOKENS("refresh_tokens", true, Action.SOFT_DELETE),
    APPLE_CREDENTIALS("apple_credentials", true, Action.SOFT_DELETE),
    PHONE_VERIFICATIONS("phone_verifications", true, Action.SOFT_DELETE),
    PROPERTIES("properties", true, Action.SOFT_DELETE),
    ROOMS("rooms", true, Action.SOFT_DELETE),
    ROOM_MEMOS("room_memos", true, Action.SOFT_DELETE),
    TENANTS("tenants", true, Action.SOFT_DELETE),
    MANAGEMENT_CONTACTS("management_contacts", true, Action.SOFT_DELETE),
    MANAGEMENT_CONTACT_PROPERTIES("management_contact_properties", false, Action.SOFT_DELETE),
    TENANT_BILLING_POLICIES("tenant_billing_policies", false, Action.SOFT_DELETE),
    ALIMTALKS("alimtalks", true, Action.SOFT_DELETE),
    ALIMTALK_OUTBOX("alimtalk_outbox", false, Action.SOFT_DELETE),
    PAYMENTS("payments", true, Action.SOFT_DELETE),
    EXPENSES("expenses", true, Action.SOFT_DELETE),
    EXPENSE_EXCEPTIONS("expense_exceptions", false, Action.SOFT_DELETE),
    NOTIFICATIONS("notifications", true, Action.SOFT_DELETE),
    NOTIFICATION_OUTBOX("notification_outbox", true, Action.SOFT_DELETE),
    USER_OVERDUE_REMINDER_SETTINGS("user_overdue_reminder_settings", true, Action.SOFT_DELETE),
    FCM_TOKENS("fcm_tokens", true, Action.HARD_DELETE),
    SMS_TEMPLATES("sms_templates", true, Action.SOFT_DELETE),
    SMS_HISTORIES("sms_histories", true, Action.SOFT_DELETE),
    SMS_RECIPIENTS("sms_recipients", false, Action.SOFT_DELETE),
    LEGACY_FEEDBACKS("legacy_feedbacks", true, Action.PRESERVE),
    CONTRACT_REGISTRATION_CANCEL_FEEDBACKS("contract_registration_cancel_feedbacks", true, Action.PRESERVE),
    CONTRACT_UPLOADS("contract_uploads", true, Action.SOFT_DELETE),
    CONTRACT_DOCUMENTS("contract_documents", true, Action.SOFT_DELETE),
    CONTRACT_SOURCES("contract_sources", true, Action.SOFT_DELETE),
    CONTRACT_OCR_ATTEMPTS("contract_ocr_attempts", true, Action.SOFT_DELETE),
    // core의 계약서 보존 정리가 분석 제안값·요청 메타데이터도 함께 지운다.
    CONTRACT_OCR_ANALYSES("contract_ocr_analyses", true, Action.SOFT_DELETE),
    CONTRACT_ANALYSIS_OWNERS("contract_analysis_owners", true, Action.HARD_DELETE),
    CONTRACT_ANALYSIS_DOCUMENTS("contract_analysis_documents", true, Action.HARD_DELETE),
    CONTRACT_OCR_OUTBOX("contract_ocr_outbox", false, Action.SOFT_DELETE),
    CONTRACT_IDEMPOTENCY_RECEIPTS("contract_idempotency_receipts", true, Action.SOFT_DELETE),
    CONTRACT_STORED_DOCUMENTS("contract_stored_documents", true, Action.PURGE_THEN_SOFT_DELETE),
    CONTRACT_TENANT_REGISTRATION_RECEIPTS("contract_tenant_registration_receipts", true, Action.SOFT_DELETE),
    CONTRACT_STORAGE_OUTBOX("contract_storage_outbox", false, Action.PRESERVE_PURGE_WORK),
    CONTRACT_OCR_ACTION_OUTBOX("contract_ocr_action_outbox", false, Action.SOFT_DELETE),
    MAINTENANCE_REQUESTS("maintenance_requests", true, Action.SOFT_DELETE),
    MAINTENANCE_QUOTES("maintenance_quotes", false, Action.SOFT_DELETE),
    MAINTENANCE_REQUEST_PHOTOS("maintenance_request_photos", true, Action.SOFT_DELETE_WITH_PURGE_RETRY);

    private final String tableName;
    private final boolean directlyOwned;
    private final Action action;

    UserDataRetentionPolicy(String tableName, boolean directlyOwned, Action action) {
        this.tableName = tableName;
        this.directlyOwned = directlyOwned;
        this.action = action;
    }

    public String tableName() {
        return tableName;
    }

    public Action action() {
        return action;
    }

    public static Set<String> directlyOwnedTables() {
        return Arrays.stream(values())
                .filter(policy -> policy.directlyOwned)
                .map(UserDataRetentionPolicy::tableName)
                .collect(Collectors.toUnmodifiableSet());
    }

    public enum Action {
        SOFT_DELETE,
        HARD_DELETE,
        PRESERVE,
        PURGE_THEN_SOFT_DELETE,
        PRESERVE_PURGE_WORK,
        SOFT_DELETE_WITH_PURGE_RETRY
    }
}
