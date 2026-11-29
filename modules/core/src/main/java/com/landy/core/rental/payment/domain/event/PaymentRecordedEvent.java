package com.landy.core.rental.payment.domain.event;

import com.landy.core.rental.payment.domain.entity.Payment;
import com.landy.core.rental.payment.domain.type.PaymentSource;

public record PaymentRecordedEvent(Long paymentId, Long userId, Long tenantId, PaymentSource source) {

    public static PaymentRecordedEvent from(Payment payment) {
        return new PaymentRecordedEvent(
                payment.getPaymentId(), payment.getUserId(), payment.getTenantId(), payment.getPaymentSource());
    }
}
