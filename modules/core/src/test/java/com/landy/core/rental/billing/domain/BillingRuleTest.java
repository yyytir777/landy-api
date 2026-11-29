package com.landy.core.rental.billing.domain;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDate;
import java.time.YearMonth;
import java.util.List;

import org.junit.jupiter.api.Test;

import com.landy.core.rental.tenant.domain.type.BillingCycle;
import com.landy.core.rental.tenant.domain.type.BillingTiming;
import com.landy.core.rental.tenant.domain.type.ChargeLine;
import com.landy.core.rental.tenant.domain.type.ChargeType;

class BillingRuleTest {

    @Test
    void monthlyPrepaidBillsOnlyReferenceDatesInsideContract() {
        BillingContractPeriod contract =
                new BillingContractPeriod(LocalDate.of(2026, 1, 15), LocalDate.of(2026, 2, 20));
        BillingTerms terms = new BillingTerms(500_000L, 50_000L, 15, BillingTiming.PREPAID, BillingCycle.MONTHLY);

        assertThat(BillingRule.billableChargeLines(contract, terms, YearMonth.of(2026, 1)))
                .containsExactly(
                        new ChargeLine(ChargeType.RENT, 500_000L), new ChargeLine(ChargeType.MAINTENANCE, 50_000L));
        assertThat(BillingRule.billableChargeLines(contract, terms, YearMonth.of(2026, 3)))
                .isEmpty();
    }

    @Test
    void timelineChoosesLatestPolicyAtOrBeforeBillingMonth() {
        List<EffectiveBillingTerms> policies = List.of(
                new EffectiveBillingTerms(
                        1L,
                        LocalDate.of(2026, 1, 1),
                        new BillingTerms(500_000L, 0L, 5, BillingTiming.PREPAID, BillingCycle.MONTHLY)),
                new EffectiveBillingTerms(
                        2L,
                        LocalDate.of(2026, 7, 1),
                        new BillingTerms(550_000L, 0L, 5, BillingTiming.PREPAID, BillingCycle.MONTHLY)));

        assertThat(BillingPolicyTimeline.findEffective(policies, YearMonth.of(2026, 6)))
                .get()
                .extracting(BillingTerms::rentPrice)
                .isEqualTo(500_000L);
        assertThat(BillingPolicyTimeline.findEffective(policies, YearMonth.of(2026, 7)))
                .get()
                .extracting(BillingTerms::rentPrice)
                .isEqualTo(550_000L);
    }
}
