package com.landy.core.rental.tenant.application;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDate;
import java.time.YearMonth;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.landy.core.fixture.TenantFixture;
import com.landy.core.rental.payment.implementation.PaymentAllocationPolicy;
import com.landy.core.rental.payment.implementation.calculation.DefaultPaymentRuleEngine;
import com.landy.core.rental.tenant.domain.entity.Tenant;
import com.landy.core.rental.tenant.domain.entity.TenantBillingPolicy;
import com.landy.core.rental.tenant.domain.type.BillingTiming;
import com.landy.core.rental.tenant.implementation.OldestOutstandingBillingCalculator;
import com.landy.core.rental.tenant.implementation.OldestOutstandingBillingCalculator.BillingData;

class OldestOutstandingBillingCalculatorTest {

    private final OldestOutstandingBillingCalculator calculator =
            new OldestOutstandingBillingCalculator(new DefaultPaymentRuleEngine(new PaymentAllocationPolicy()));

    @Test
    @DisplayName("납부일 당일에는 미납이 아니고 다음 날부터 미납이다")
    void startsOutstandingOnDayAfterDueDate() {
        Tenant tenant = tenant(LocalDate.of(2026, 7, 1), null, 5);
        BillingData billingData = billingData(List.of(policy("2026-07", 500_000L, 0L, 5)), Map.of());

        var dueDate = calculator.calculate(tenant, LocalDate.of(2026, 7, 5), billingData);
        var followingDay = calculator.calculate(tenant, LocalDate.of(2026, 7, 6), billingData);

        assertThat(dueDate.oldest()).isEmpty();
        assertThat(followingDay.oldest()).get().satisfies(outstanding -> {
            assertThat(outstanding.billingMonth()).isEqualTo(YearMonth.of(2026, 7));
            assertThat(outstanding.dueDate()).isEqualTo(LocalDate.of(2026, 7, 5));
            assertThat(outstanding.remainingAmount()).isEqualTo(500_000L);
        });
    }

    @Test
    @DisplayName("31일 납부일은 짧은 달의 말일로 보정하고 월 경계를 넘은 다음 날부터 미납이다")
    void adjustsDay31ToEndOfMonth() {
        Tenant tenant = tenant(LocalDate.of(2026, 2, 1), null, 31);
        BillingData billingData = billingData(List.of(policy("2026-02", 500_000L, 0L, 31)), Map.of());

        var februaryEnd = calculator.calculate(tenant, LocalDate.of(2026, 2, 28), billingData);
        var marchFirst = calculator.calculate(tenant, LocalDate.of(2026, 3, 1), billingData);

        assertThat(februaryEnd.oldest()).isEmpty();
        assertThat(marchFirst.oldest()).get().satisfies(outstanding -> {
            assertThat(outstanding.billingMonth()).isEqualTo(YearMonth.of(2026, 2));
            assertThat(outstanding.dueDate()).isEqualTo(LocalDate.of(2026, 2, 28));
        });
    }

    @Test
    @DisplayName("여러 미정산 월 중 가장 오래된 월을 선택하고 잔액을 모두 합산한다")
    void selectsOldestOfMultipleOutstandingMonths() {
        Tenant tenant = tenant(LocalDate.of(2026, 5, 1), null, 5);
        BillingData billingData = billingData(
                List.of(policy("2026-05", 500_000L, 0L, 5)),
                Map.of(YearMonth.of(2026, 5), 100_000L, YearMonth.of(2026, 6), 200_000L));

        var calculation = calculator.calculate(tenant, LocalDate.of(2026, 7, 10), billingData);

        assertThat(calculation.oldest()).get().satisfies(outstanding -> {
            assertThat(outstanding.billingMonth()).isEqualTo(YearMonth.of(2026, 5));
            assertThat(outstanding.remainingAmount()).isEqualTo(400_000L);
        });
        assertThat(calculation.outstandingBillings())
                .extracting(OldestOutstandingBillingCalculator.OutstandingBilling::billingMonth)
                .containsExactly(YearMonth.of(2026, 5), YearMonth.of(2026, 6), YearMonth.of(2026, 7));
        assertThat(calculation.totalOutstandingAmount()).isEqualTo(1_200_000L);
    }

    @Test
    @DisplayName("부분 납부는 남은 금액을 유지하고 완납한 청구 월은 제외한다")
    void keepsPartialAndExcludesFullyPaidMonth() {
        Tenant tenant = tenant(LocalDate.of(2026, 5, 1), null, 5);
        BillingData billingData = billingData(
                List.of(policy("2026-05", 500_000L, 50_000L, 5)),
                Map.of(YearMonth.of(2026, 5), 550_000L, YearMonth.of(2026, 6), 200_000L));

        var calculation =
                calculator.calculateThrough(tenant, LocalDate.of(2026, 7, 10), YearMonth.of(2026, 6), billingData);

        assertThat(calculation.outstandingBillings()).singleElement().satisfies(outstanding -> {
            assertThat(outstanding.billingMonth()).isEqualTo(YearMonth.of(2026, 6));
            assertThat(outstanding.totalCharge()).isEqualTo(550_000L);
            assertThat(outstanding.paidAmount()).isEqualTo(200_000L);
            assertThat(outstanding.remainingAmount()).isEqualTo(350_000L);
        });
    }

    @Test
    @DisplayName("청구 월 당시의 정책 변경 이력으로 납부일과 청구액을 계산한다")
    void appliesHistoricalPolicyForEachBillingMonth() {
        Tenant tenant = tenant(LocalDate.of(2026, 5, 1), null, 5);
        BillingData billingData = billingData(
                List.of(policy("2026-05", 500_000L, 0L, 5), policy("2026-06", 650_000L, 50_000L, 20)),
                Map.of(YearMonth.of(2026, 5), 500_000L, YearMonth.of(2026, 6), 300_000L));

        var calculation =
                calculator.calculateThrough(tenant, LocalDate.of(2026, 7, 10), YearMonth.of(2026, 6), billingData);

        assertThat(calculation.outstandingBillings()).singleElement().satisfies(outstanding -> {
            assertThat(outstanding.billingMonth()).isEqualTo(YearMonth.of(2026, 6));
            assertThat(outstanding.dueDate()).isEqualTo(LocalDate.of(2026, 6, 20));
            assertThat(outstanding.totalCharge()).isEqualTo(700_000L);
            assertThat(outstanding.remainingAmount()).isEqualTo(400_000L);
        });
    }

    @Test
    @DisplayName("납부 예정일이 계약 기간 안인 월만 포함하고 종료 계약의 기존 미납은 유지한다")
    void respectsContractBoundariesAndKeepsEndedContractOutstanding() {
        Tenant tenant = tenant(LocalDate.of(2026, 5, 10), LocalDate.of(2026, 6, 20), 5);
        BillingData billingData = billingData(
                List.of(
                        policy("2026-05", 500_000L, 0L, 5),
                        policy("2026-06", 600_000L, 0L, 15),
                        policy("2026-07", 700_000L, 0L, 5)),
                Map.of());

        var calculation = calculator.calculate(tenant, LocalDate.of(2026, 8, 1), billingData);

        assertThat(calculation.outstandingBillings()).singleElement().satisfies(outstanding -> {
            assertThat(outstanding.billingMonth()).isEqualTo(YearMonth.of(2026, 6));
            assertThat(outstanding.dueDate()).isEqualTo(LocalDate.of(2026, 6, 15));
            assertThat(outstanding.remainingAmount()).isEqualTo(600_000L);
        });
    }

    @Test
    @DisplayName("계약 종료 후 도래하는 마지막 후불 회차는 납부일 다음 날부터 미정산이다")
    void keepsFinalPostpaidBillingAfterContractEnd() {
        Tenant tenant = TenantFixture.builder()
                .tenantId(10L)
                .rentPrice(500_000L)
                .paymentDay(5)
                .billingTiming(BillingTiming.POSTPAID)
                .startDate(LocalDate.of(2026, 7, 1))
                .endDate(LocalDate.of(2026, 7, 31))
                .build();
        BillingData billingData =
                billingData(List.of(policy("2026-07", 500_000L, 0L, 5, BillingTiming.POSTPAID)), Map.of());

        var dueDate = calculator.calculate(tenant, LocalDate.of(2026, 8, 5), billingData);
        var followingDay = calculator.calculate(tenant, LocalDate.of(2026, 8, 6), billingData);

        assertThat(dueDate.oldest()).isEmpty();
        assertThat(followingDay.oldest()).get().satisfies(outstanding -> {
            assertThat(outstanding.billingMonth()).isEqualTo(YearMonth.of(2026, 7));
            assertThat(outstanding.dueDate()).isEqualTo(LocalDate.of(2026, 8, 5));
        });
    }

    @Test
    @DisplayName("후불이어도 청구 기준일이 계약 시작 전이면 미정산에서 제외한다")
    void excludesPostpaidBillingWhoseReferenceDateIsOutsideContract() {
        Tenant tenant = TenantFixture.builder()
                .tenantId(10L)
                .rentPrice(500_000L)
                .paymentDay(5)
                .billingTiming(BillingTiming.POSTPAID)
                .startDate(LocalDate.of(2026, 7, 10))
                .endDate(LocalDate.of(2026, 7, 31))
                .build();
        BillingData billingData =
                billingData(List.of(policy("2026-07", 500_000L, 0L, 5, BillingTiming.POSTPAID)), Map.of());

        var calculation = calculator.calculate(tenant, LocalDate.of(2026, 8, 6), billingData);

        assertThat(calculation.oldest()).isEmpty();
    }

    @Test
    @DisplayName("정책 이력이 없는 legacy 경로도 임차인의 후불 방식을 유지한다")
    void fallbackPolicyKeepsTenantPostpaidTiming() {
        Tenant tenant = TenantFixture.builder()
                .tenantId(10L)
                .rentPrice(500_000L)
                .paymentDay(5)
                .billingTiming(BillingTiming.POSTPAID)
                .startDate(LocalDate.of(2026, 7, 1))
                .build();

        TenantBillingPolicy resolved =
                calculator.resolveBillingPolicy(tenant, YearMonth.of(2026, 7), BillingData.empty());

        assertThat(resolved.getBillingTiming()).isEqualTo(BillingTiming.POSTPAID);
        assertThat(resolved.calculateDueDate(YearMonth.of(2026, 7))).isEqualTo(LocalDate.of(2026, 8, 5));
    }

    private Tenant tenant(LocalDate startDate, LocalDate endDate, int paymentDay) {
        return TenantFixture.builder()
                .tenantId(10L)
                .rentPrice(500_000L)
                .paymentDay(paymentDay)
                .startDate(startDate)
                .endDate(endDate)
                .build();
    }

    private BillingData billingData(List<TenantBillingPolicy> policies, Map<YearMonth, Long> paidAmounts) {
        return new BillingData(policies, paidAmounts);
    }

    private TenantBillingPolicy policy(String effectiveFromMonth, long rentPrice, long maintenanceFee, int paymentDay) {
        return policy(effectiveFromMonth, rentPrice, maintenanceFee, paymentDay, BillingTiming.PREPAID);
    }

    private TenantBillingPolicy policy(
            String effectiveFromMonth,
            long rentPrice,
            long maintenanceFee,
            int paymentDay,
            BillingTiming billingTiming) {
        return TenantBillingPolicy.builder()
                .tenantId(10L)
                .effectiveFromMonth(YearMonth.parse(effectiveFromMonth).atDay(1))
                .rentPrice(rentPrice)
                .maintenanceFee(maintenanceFee)
                .paymentDay(paymentDay)
                .billingTiming(billingTiming)
                .build();
    }
}
