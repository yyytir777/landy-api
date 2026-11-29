package com.landy.core.rental.payment.application.calculation;

import java.time.LocalDate;
import java.time.YearMonth;
import java.util.List;

import com.landy.core.rental.payment.domain.type.PaymentSource;

public interface PaymentRuleEngine {

    PaymentDraft createDraft(
            PaymentAccountSnapshot account,
            YearMonth billingMonth,
            LocalDate paidAt,
            long amount,
            Long requestedRentAmount,
            Long requestedMaintenanceAmount,
            PaymentSource source,
            LocalDate today);

    List<PaymentDraft> initialHistory(PaymentAccountSnapshot account, LocalDate today, int maxMonths);

    List<PaymentDraft> settle(PaymentAccountSnapshot account, LocalDate paidAt);

    OutstandingCalculation calculateOutstanding(
            PaymentAccountSnapshot account, LocalDate asOfDate, YearMonth lastBillingMonth);

    OutstandingCalculation calculateCollectible(
            PaymentAccountSnapshot account, LocalDate asOfDate, YearMonth lastBillingMonth);
}
