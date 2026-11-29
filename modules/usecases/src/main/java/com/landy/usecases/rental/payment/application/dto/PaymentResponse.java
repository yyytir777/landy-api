package com.landy.usecases.rental.payment.application.dto;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.YearMonth;

import com.landy.usecases.rental.payment.application.type.ExternalPaymentSource;

public record PaymentResponse(
        Long paymentId,
        Long tenantId,
        YearMonth billingMonth,
        LocalDate paidAt,
        Long amount,
        /** 사용자가 명시하거나 서버가 청구 조건의 관리비 우선 규칙으로 확정해 저장한 임대료 몫이다. */
        Long rentAmount,
        Long maintenanceAmount,
        ExternalPaymentSource paymentSource,
        LocalDateTime updatedAt) {

    public static PaymentResponse of(
            Long paymentId,
            Long tenantId,
            YearMonth billingMonth,
            LocalDate paidAt,
            Long amount,
            Long rentAmount,
            Long maintenanceAmount,
            ExternalPaymentSource paymentSource,
            LocalDateTime updatedAt) {
        return new PaymentResponse(
                paymentId,
                tenantId,
                billingMonth,
                paidAt,
                amount,
                rentAmount,
                maintenanceAmount,
                paymentSource,
                updatedAt);
    }
}
