package com.landy.admin.domain.type;

/**
 * {@code notification_outbox.status} 저장값이다.
 *
 * <p>관리자와 사용자 경로의 발송기가 같은 상태로 outbox 행을 선점하므로 상수를 core와 같게 둔다.
 */
public enum AdminNotificationDeliveryStatus {
    PENDING,
    SENDING,
    SENT,
    FAILED,
    SKIPPED
}
