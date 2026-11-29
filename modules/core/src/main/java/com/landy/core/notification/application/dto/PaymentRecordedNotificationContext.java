package com.landy.core.notification.application.dto;

/** 납부 저장 구조와 무관하게 납부 확인 알림을 만들기 위한 공통 입력이다. */
public record PaymentRecordedNotificationContext(
        Long userId, Long tenantId, Long paymentId, String displayLabel, String chargeLabel) {

    public PaymentRecordedNotificationContext {
        if (tenantId == null || paymentId == null) {
            throw new IllegalArgumentException("납부 확인 알림 대상 임차인과 납부 건이 모두 필요합니다.");
        }
    }

    public static PaymentRecordedNotificationContext forTenant(
            Long userId, Long tenantId, Long paymentId, String displayLabel, String chargeLabel) {
        return new PaymentRecordedNotificationContext(userId, tenantId, paymentId, displayLabel, chargeLabel);
    }
}
