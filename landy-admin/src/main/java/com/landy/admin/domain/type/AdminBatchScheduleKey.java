package com.landy.admin.domain.type;

import lombok.Getter;
import lombok.RequiredArgsConstructor;

/**
 * 관리자가 조회·변경하는 {@code batch_schedules} 예약 키와 화면 표시 정보다.
 *
 * <p>실행 시각과 기본 cron은 landy-batch가 소유하고, 관리자는 DB 행과 이 표시 정보만 쓴다. 실행 모듈끼리 참조하지
 * 않으므로 키와 Job 이름은 {@code batch-operations-contract.tsv} 대조 테스트로 실행기와 맞춘다.
 */
@Getter
@RequiredArgsConstructor
public enum AdminBatchScheduleKey {
    DAILY_NOTIFICATION("dailyNotificationJob", "일일 알림 생성"),
    DAILY_NOTIFICATION_RETRY("dailyNotificationJob", "일일 알림 재시작"),
    DUE_ALIMTALK("dueAlimtalkJob", "납부일 알림톡 발송"),
    DUE_ALIMTALK_RETRY("dueAlimtalkJob", "납부일 알림톡 재시작"),
    DAILY_DISPATCH_AUDIT("dailyDispatchAuditJob", "일일 발송 점검"),
    SILENT_WAKEUP("silentWakeupJob", "Silent wakeup 발송"),
    REFRESH_TOKEN_HISTORY_CLEANUP("refreshTokenHistoryCleanupJob", "Refresh token 이력 정리"),
    MAINTENANCE_REQUEST_EXPIRY("maintenanceRequestExpiryJob", "집수리 요청 만료"),
    MAINTENANCE_PHOTO_CLEANUP("maintenancePhotoCleanupJob", "집수리 사진 정리"),
    SUBSCRIPTION_RECONCILIATION("subscriptionReconciliationJob", "구독 동기화");

    private final String jobName;
    private final String label;
}
