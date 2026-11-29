package com.landy.admin.domain.type;

/** {@code notifications.type} 저장값이다. 관리자가 적재한 알림을 사용자 앱이 같은 값으로 읽으므로 상수를 core와 같게 둔다. */
public enum AdminNotificationType {
    DUE,
    OVERDUE,
    CONTRACT_EXPIRING,
    CONTRACT_STARTING,
    CUSTOM,
    PAYMENT_RECORDED,
    CONTRACT_REGISTERED,
    CONTRACT_FAILED
}
