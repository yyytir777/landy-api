package com.landy.core.rental.payment.application.calculation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.LocalDate;
import java.time.YearMonth;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import com.landy.core.rental.billing.domain.BillingContractPeriod;
import com.landy.core.rental.billing.domain.BillingTerms;
import com.landy.core.rental.billing.domain.EffectiveBillingTerms;
import com.landy.core.rental.payment.domain.type.PaymentSource;
import com.landy.core.rental.payment.implementation.PaymentAllocationPolicy;
import com.landy.core.rental.payment.implementation.calculation.DefaultPaymentRuleEngine;
import com.landy.core.rental.tenant.domain.type.BillingCycle;
import com.landy.core.rental.tenant.domain.type.BillingTiming;
import com.landy.core.rental.tenant.domain.type.TenantCollectionStatus;
import com.landy.usecases.global.exception.BusinessException;
import com.landy.usecases.global.exception.ErrorCode;

class PaymentRuleEngineTest {

    private final PaymentRuleEngine engine = new DefaultPaymentRuleEngine(new PaymentAllocationPolicy());

    @Test
    void distinguishesOutsideContractFromNonBillableYearlyMonth() {
        PaymentAccountSnapshot yearly = account(
                LocalDate.of(2026, 3, 1), LocalDate.of(2027, 2, 28), 10_000_000L, 0L, Map.of(), BillingCycle.ONE_TIME);

        assertThatThrownBy(() -> engine.createDraft(
                        yearly,
                        YearMonth.of(2026, 6),
                        LocalDate.of(2026, 6, 5),
                        100_000L,
                        null,
                        null,
                        PaymentSource.MANUAL,
                        LocalDate.of(2026, 9, 10)))
                .isInstanceOf(BusinessException.class)
                .extracting("errorCode")
                .isEqualTo(ErrorCode.PAYMENT_NOT_BILLABLE);

        assertThatThrownBy(() -> engine.createDraft(
                        yearly,
                        YearMonth.of(2026, 2),
                        LocalDate.of(2026, 2, 5),
                        100_000L,
                        null,
                        null,
                        PaymentSource.MANUAL,
                        LocalDate.of(2026, 9, 10)))
                .isInstanceOfSatisfying(
                        PaymentRuleViolationException.class,
                        exception -> assertThat(exception.violation())
                                .isEqualTo(PaymentRuleViolation.BILLING_MONTH_OUTSIDE_CONTRACT));
    }

    @Test
    void settlesOldestDueInstallmentsAndSkipsAlreadyCompleteMonth() {
        Map<YearMonth, RecordedPaymentSnapshot> payments = Map.of(
                YearMonth.of(2026, 7),
                new RecordedPaymentSnapshot(71L, YearMonth.of(2026, 7), 550_000L, 500_000L, 50_000L),
                YearMonth.of(2026, 8),
                new RecordedPaymentSnapshot(81L, YearMonth.of(2026, 8), 100_000L, 50_000L, 50_000L));

        List<PaymentDraft> drafts = engine.settle(
                account(LocalDate.of(2026, 7, 1), null, 500_000L, 50_000L, payments), LocalDate.of(2026, 9, 10));

        assertThat(drafts)
                .extracting(PaymentDraft::billingMonth)
                .containsExactly(YearMonth.of(2026, 8), YearMonth.of(2026, 9));
        assertThat(drafts.getFirst().storedPaymentId()).isEqualTo(81L);
        assertThat(drafts).extracting(PaymentDraft::amount).containsOnly(550_000L);
    }

    @Test
    void initialHistoryIsBoundedAndOnlyIncludesPastDueMonths() {
        List<PaymentDraft> drafts = engine.initialHistory(
                account(LocalDate.of(2010, 1, 1), null, 100_000L, 0L, Map.of()), LocalDate.of(2026, 9, 5), 120);

        assertThat(drafts).hasSize(119);
        assertThat(drafts.getFirst().billingMonth()).isEqualTo(YearMonth.of(2016, 10));
        assertThat(drafts.getLast().billingMonth()).isEqualTo(YearMonth.of(2026, 8));
        assertThat(drafts).extracting(PaymentDraft::paymentSource).containsOnly(PaymentSource.INITIALIZED);
    }

    @Test
    void initialHistoryUsesEachMonthsChargesAndSkipsZeroChargeMonths() {
        PaymentAccountSnapshot account = new PaymentAccountSnapshot(
                new BillingContractPeriod(LocalDate.of(2026, 7, 1), null),
                List.of(
                        new EffectiveBillingTerms(
                                1L,
                                LocalDate.of(2026, 7, 1),
                                new BillingTerms(0L, 0L, 5, BillingTiming.PREPAID, BillingCycle.MONTHLY)),
                        new EffectiveBillingTerms(
                                2L,
                                LocalDate.of(2026, 8, 1),
                                new BillingTerms(0L, 50_000L, 5, BillingTiming.PREPAID, BillingCycle.MONTHLY)),
                        new EffectiveBillingTerms(
                                3L,
                                LocalDate.of(2026, 9, 1),
                                new BillingTerms(500_000L, 0L, 5, BillingTiming.PREPAID, BillingCycle.MONTHLY))),
                Map.of());

        List<PaymentDraft> drafts = engine.initialHistory(account, LocalDate.of(2026, 9, 16), 120);

        assertThat(drafts)
                .containsExactly(
                        new PaymentDraft(
                                null,
                                YearMonth.of(2026, 8),
                                LocalDate.of(2026, 8, 5),
                                50_000L,
                                0L,
                                50_000L,
                                PaymentSource.INITIALIZED),
                        new PaymentDraft(
                                null,
                                YearMonth.of(2026, 9),
                                LocalDate.of(2026, 9, 5),
                                500_000L,
                                500_000L,
                                0L,
                                PaymentSource.INITIALIZED));
    }

    @Test
    void calculatesOnlyPastDueOutstandingInstallments() {
        PaymentAccountSnapshot account = account(
                LocalDate.of(2026, 7, 1),
                null,
                500_000L,
                50_000L,
                Map.of(
                        YearMonth.of(2026, 7),
                        new RecordedPaymentSnapshot(1L, YearMonth.of(2026, 7), 200_000L, 150_000L, 50_000L)));

        OutstandingCalculation result =
                engine.calculateOutstanding(account, LocalDate.of(2026, 9, 5), YearMonth.of(2026, 9));

        assertThat(result.installments()).hasSize(2);
        assertThat(result.installments().getFirst().billingMonth()).isEqualTo(YearMonth.of(2026, 7));
        assertThat(result.installments().getFirst().remainingAmount()).isEqualTo(350_000L);
        assertThat(result.installments().getFirst().status()).isEqualTo(TenantCollectionStatus.OVERDUE);
        assertThat(result.installments().getLast().status()).isEqualTo(TenantCollectionStatus.OVERDUE);

        OutstandingCalculation collectible =
                engine.calculateCollectible(account, LocalDate.of(2026, 9, 5), YearMonth.of(2026, 9));
        assertThat(collectible.installments()).hasSize(3);
        assertThat(collectible.installments().getLast().billingMonth()).isEqualTo(YearMonth.of(2026, 9));
        assertThat(collectible.installments().getLast().status()).isEqualTo(TenantCollectionStatus.SCHEDULED);
    }

    private PaymentAccountSnapshot account(
            LocalDate startDate,
            LocalDate endDate,
            long rent,
            long maintenance,
            Map<YearMonth, RecordedPaymentSnapshot> payments) {
        return account(startDate, endDate, rent, maintenance, payments, BillingCycle.MONTHLY);
    }

    private PaymentAccountSnapshot account(
            LocalDate startDate,
            LocalDate endDate,
            long rent,
            long maintenance,
            Map<YearMonth, RecordedPaymentSnapshot> payments,
            BillingCycle cycle) {
        return new PaymentAccountSnapshot(
                new BillingContractPeriod(startDate, endDate),
                List.of(new EffectiveBillingTerms(
                        1L,
                        startDate.withDayOfMonth(1),
                        new BillingTerms(rent, maintenance, 5, BillingTiming.PREPAID, cycle))),
                payments);
    }
}
