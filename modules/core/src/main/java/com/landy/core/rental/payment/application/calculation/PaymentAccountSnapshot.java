package com.landy.core.rental.payment.application.calculation;

import java.time.YearMonth;
import java.util.List;
import java.util.Map;

import com.landy.core.rental.billing.domain.BillingContractPeriod;
import com.landy.core.rental.billing.domain.EffectiveBillingTerms;

public record PaymentAccountSnapshot(
        BillingContractPeriod contract,
        List<EffectiveBillingTerms> policies,
        Map<YearMonth, RecordedPaymentSnapshot> payments) {

    public PaymentAccountSnapshot {
        policies = List.copyOf(policies);
        payments = Map.copyOf(payments);
    }
}
