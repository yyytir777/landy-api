package com.landy.core.rental.billing.domain;

import java.time.YearMonth;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;

public final class BillingPolicyTimeline {

    private BillingPolicyTimeline() {}

    public static Optional<BillingTerms> findEffective(List<EffectiveBillingTerms> policies, YearMonth billingMonth) {
        return policies.stream()
                .filter(policy -> !policy.effectiveFromMonth().isAfter(billingMonth.atDay(1)))
                .max(Comparator.comparing(EffectiveBillingTerms::effectiveFromMonth)
                        .thenComparing(policy -> policy.policyId() == null ? 0L : policy.policyId()))
                .map(EffectiveBillingTerms::terms);
    }
}
