package com.landy.core.rental.payment.application.calculation;

import java.time.LocalDate;
import java.time.YearMonth;

import com.landy.core.rental.payment.domain.type.PaymentSource;

public record PaymentDraft(
        Long storedPaymentId,
        YearMonth billingMonth,
        LocalDate paidAt,
        long amount,
        long rentAmount,
        long maintenanceAmount,
        PaymentSource paymentSource) {}
