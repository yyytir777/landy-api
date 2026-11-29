package com.landy.batch.global.domain.batch;

/**
 * 배치 실행기가 정의하는 Step 이름이다. 각 JobConfig는 자기 Step 이름 상수로 이 값을 참조한다.
 *
 * <p>관리자 이력 화면은 Step 처리 형태를 landy-admin의 별도 목록으로 분류한다. 실행 모듈끼리 참조하지 않으므로 실제
 * Step 정의와 그 목록은 {@code batch-operations-contract.tsv} 대조 테스트로 맞춘다.
 */
public final class BatchStepMetadata {

    public static final String DAILY_NOTIFICATION_GENERATION_STEP_NAME = "generateDailyNotificationByUserStep";
    public static final String DAILY_NOTIFICATION_OUTBOX_DISPATCH_STEP_NAME = "dispatchDailyNotificationOutboxStep";
    public static final String DUE_ALIMTALK_GENERATION_STEP_NAME = "generateDueAlimtalkOutboxByUserStep";
    public static final String DUE_ALIMTALK_OUTBOX_DISPATCH_STEP_NAME = "dispatchDueAlimtalkOutboxStep";
    public static final String DAILY_DISPATCH_AUDIT_STEP_NAME = "auditUnresolvedDispatchStep";
    public static final String SILENT_WAKEUP_SEND_STEP_NAME = "sendSilentWakeupStep";
    public static final String REFRESH_TOKEN_HISTORY_CLEANUP_STEP_NAME = "deleteExpiredRefreshTokenHistoryStep";
    public static final String MAINTENANCE_REQUEST_EXPIRY_STEP_NAME = "expireMaintenanceRequestsStep";
    public static final String MAINTENANCE_PHOTO_CLEANUP_STEP_NAME = "cleanupMaintenancePhotosStep";

    public static final String SUBSCRIPTION_RECONCILIATION_STEP_NAME = "reconcileSubscriptionsStep";

    private BatchStepMetadata() {}
}
