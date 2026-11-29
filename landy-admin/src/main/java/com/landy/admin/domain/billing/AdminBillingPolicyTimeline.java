package com.landy.admin.domain.billing;

import java.time.YearMonth;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;

/** 귀속월에 유효한 청구 조건을 고른다. 적용 시작월이 같으면 나중에 저장된 정책(큰 ID)이 이긴다. */
public final class AdminBillingPolicyTimeline {

    private AdminBillingPolicyTimeline() {}

    public static Optional<AdminBillingTerms> findEffective(
            List<AdminEffectiveBillingTerms> policies, YearMonth billingMonth) {
        return policies.stream()
                .filter(policy -> !policy.effectiveFromMonth().isAfter(billingMonth.atDay(1)))
                .max(Comparator.comparing(AdminEffectiveBillingTerms::effectiveFromMonth)
                        .thenComparing(policy -> policy.policyId() == null ? 0L : policy.policyId()))
                .map(AdminEffectiveBillingTerms::terms);
    }
}
