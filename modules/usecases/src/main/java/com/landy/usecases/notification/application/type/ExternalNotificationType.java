package com.landy.usecases.notification.application.type;

/** API 요청·응답에 노출하는 NotificationType 계약 값이다. */
public enum ExternalNotificationType {
    DUE,
    OVERDUE,
    CONTRACT_EXPIRING,
    CONTRACT_STARTING,
    CUSTOM,
    PAYMENT_RECORDED,
    CONTRACT_REGISTERED,
    CONTRACT_FAILED
}
