package com.landy.batch.notification.implementation.policy;

import com.landy.core.rental.payment.application.calculation.PaymentAccountSnapshot;
import com.landy.core.rental.tenant.domain.type.ContractType;

/** 일일 예약 알림 판단에 필요한 청구 스냅샷·표시 문구·사용자/계약 수신 설정이다. 미납 알림은 매일 판단한다. */
public record BillingNotificationContext(
        PaymentAccountSnapshot account,
        String displayLabel,
        String chargeLabel,
        boolean contractNotifyEnabled,
        boolean dueEnabled,
        boolean overdueEnabled,
        boolean contractExpiryEnabled,
        boolean contractStartEnabled,
        ContractType contractType) {}
