package com.landy.core.rental.tenant.application;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDate;
import java.time.YearMonth;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.landy.core.fixture.TenantFixture;
import com.landy.core.rental.payment.implementation.PaymentAllocationPolicy;
import com.landy.core.rental.payment.implementation.calculation.DefaultPaymentRuleEngine;
import com.landy.core.rental.tenant.domain.entity.Tenant;
import com.landy.core.rental.tenant.domain.entity.TenantBillingPolicy;
import com.landy.core.rental.tenant.domain.type.BillingCycle;
import com.landy.core.rental.tenant.domain.type.TenantCollectionStatus;
import com.landy.core.rental.tenant.implementation.OldestOutstandingBillingCalculator;
import com.landy.core.rental.tenant.implementation.OldestOutstandingBillingCalculator.BillingData;

/** 계약 총액 일시납의 최초 채무와 월별 관리비 미정산을 검증한다. */
class YearlyRentOutstandingBillingTest {

    private static final long YEARLY_RENT = 10_000_000L;
    private static final long MAINTENANCE_FEE = 100_000L;

    private final OldestOutstandingBillingCalculator calculator =
            new OldestOutstandingBillingCalculator(new DefaultPaymentRuleEngine(new PaymentAllocationPolicy()));

    @Test
    @DisplayName("일시납 총액을 완납하면 종료 후 13개월차에도 유령 미납이 생기지 않는다")
    void allInclusivePaidYearHasNoPhantomOutstanding() {
        Tenant tenant = yearlyTenant(LocalDate.of(2026, 3, 1));
        BillingData billingData =
                new BillingData(List.of(yearlyPolicy(0L)), Map.of(YearMonth.of(2026, 3), YEARLY_RENT));

        var calculation = calculator.calculate(tenant, LocalDate.of(2027, 5, 10), billingData);

        assertThat(calculation.outstandingBillings()).isEmpty();
    }

    @Test
    @DisplayName("관리비 없는 연세 미납은 다음 연 납부 주기까지 미납으로 유지한다")
    void unpaidYearlyRentIsSingleAnchorMonthOutstanding() {
        Tenant tenant = yearlyTenant(LocalDate.of(2026, 3, 1));
        BillingData billingData = new BillingData(List.of(yearlyPolicy(0L)), Map.of());

        var calculation = calculator.calculate(tenant, LocalDate.of(2026, 12, 10), billingData);

        assertThat(calculation.outstandingBillings()).singleElement().satisfies(outstanding -> {
            assertThat(outstanding.billingMonth()).isEqualTo(YearMonth.of(2026, 3));
            assertThat(outstanding.dueDate()).isEqualTo(LocalDate.of(2026, 3, 5));
            assertThat(outstanding.status()).isEqualTo(TenantCollectionStatus.UNPAID);
            assertThat(outstanding.rentAmount()).isEqualTo(YEARLY_RENT);
            assertThat(outstanding.maintenanceFee()).isZero();
            assertThat(outstanding.remainingAmount()).isEqualTo(YEARLY_RENT);
        });
    }

    @Test
    @DisplayName("연세와 관리비를 분리 청구하면 비앵커월은 관리비만 미납 대상이다")
    void maintenanceOnlyMonthsAreBilledMonthly() {
        Tenant tenant = yearlyTenant(LocalDate.of(2026, 3, 1));
        BillingData billingData = new BillingData(
                List.of(yearlyPolicy(MAINTENANCE_FEE)),
                Map.of(YearMonth.of(2026, 3), YEARLY_RENT + MAINTENANCE_FEE, YearMonth.of(2026, 4), MAINTENANCE_FEE));

        var calculation = calculator.calculate(tenant, LocalDate.of(2026, 6, 10), billingData);

        assertThat(calculation.outstandingBillings())
                .satisfiesExactly(
                        may -> {
                            assertThat(may.billingMonth()).isEqualTo(YearMonth.of(2026, 5));
                            assertThat(may.rentAmount()).isZero();
                            assertThat(may.maintenanceFee()).isEqualTo(MAINTENANCE_FEE);
                            assertThat(may.remainingAmount()).isEqualTo(MAINTENANCE_FEE);
                        },
                        june -> {
                            assertThat(june.billingMonth()).isEqualTo(YearMonth.of(2026, 6));
                            assertThat(june.remainingAmount()).isEqualTo(MAINTENANCE_FEE);
                        });
    }

    @Test
    @DisplayName("월중 시작 계약에서 납부일이 시작일보다 이르더라도 첫 달 연세와 관리비가 미납으로 잡힌다")
    void midMonthStartFirstYearlyChargeIsTracked() {
        Tenant tenant = yearlyTenant(LocalDate.of(2026, 3, 20));
        BillingData billingData = new BillingData(List.of(yearlyPolicy(MAINTENANCE_FEE)), Map.of());

        var calculation = calculator.calculate(tenant, LocalDate.of(2026, 4, 1), billingData);

        assertThat(calculation.outstandingBillings()).singleElement().satisfies(outstanding -> {
            assertThat(outstanding.billingMonth()).isEqualTo(YearMonth.of(2026, 3));
            assertThat(outstanding.rentAmount()).isEqualTo(YEARLY_RENT);
            assertThat(outstanding.maintenanceFee()).isEqualTo(MAINTENANCE_FEE);
            assertThat(outstanding.remainingAmount()).isEqualTo(YEARLY_RENT + MAINTENANCE_FEE);
        });
    }

    @Test
    @DisplayName("월중 시작 계약은 due가 시작일로 클램프돼 시작일 전에는 미납으로 잡히지 않는다")
    void noOutstandingBeforeContractStart() {
        Tenant tenant = yearlyTenant(LocalDate.of(2026, 3, 20));
        BillingData billingData = new BillingData(List.of(yearlyPolicy(MAINTENANCE_FEE)), Map.of());

        var beforeStart = calculator.calculate(tenant, LocalDate.of(2026, 3, 10), billingData);
        var afterStart = calculator.calculate(tenant, LocalDate.of(2026, 3, 21), billingData);

        assertThat(beforeStart.outstandingBillings()).isEmpty();
        assertThat(afterStart.outstandingBillings()).singleElement().satisfies(outstanding -> {
            assertThat(outstanding.dueDate()).isEqualTo(LocalDate.of(2026, 3, 20));
            assertThat(outstanding.remainingAmount()).isEqualTo(YEARLY_RENT + MAINTENANCE_FEE);
        });
    }

    @Test
    @DisplayName("기존 첫 달 연세 납부에는 관리비 잔액이 남고 종료월 납부를 첫 달로 옮기지 않는다")
    void existingFinalMonthPaymentDoesNotSettleFirstMonthMaintenance() {
        Tenant tenant = TenantFixture.builder()
                .tenantId(10L)
                .rentPrice(YEARLY_RENT)
                .maintenanceFee(MAINTENANCE_FEE)
                .paymentDay(5)
                .rentBillingCycle(BillingCycle.ONE_TIME)
                .startDate(LocalDate.of(2026, 3, 20))
                .endDate(LocalDate.of(2027, 3, 19))
                .build();
        YearMonth firstMonth = YearMonth.of(2026, 3);
        Map<YearMonth, Long> existingPayments = new HashMap<>();
        existingPayments.put(firstMonth, YEARLY_RENT);
        // 이전 청구 규칙으로 납부한 2026-04~2027-03 관리비는 원래 귀속월 그대로 남는다.
        for (int month = 1; month <= 12; month++) {
            existingPayments.put(firstMonth.plusMonths(month), MAINTENANCE_FEE);
        }
        BillingData billingData = new BillingData(List.of(yearlyPolicy(MAINTENANCE_FEE)), existingPayments);

        var calculation = calculator.calculate(tenant, LocalDate.of(2027, 4, 1), billingData);

        assertThat(calculation.outstandingBillings()).singleElement().satisfies(outstanding -> {
            assertThat(outstanding.billingMonth()).isEqualTo(firstMonth);
            assertThat(outstanding.paidAmount()).isEqualTo(YEARLY_RENT);
            assertThat(outstanding.remainingAmount()).isEqualTo(MAINTENANCE_FEE);
            assertThat(outstanding.status()).isEqualTo(TenantCollectionStatus.OVERDUE);
        });
    }

    private Tenant yearlyTenant(LocalDate startDate) {
        return TenantFixture.builder()
                .tenantId(10L)
                .rentPrice(YEARLY_RENT)
                .paymentDay(5)
                .rentBillingCycle(BillingCycle.ONE_TIME)
                .startDate(startDate)
                .endDate(startDate.plusYears(1).minusDays(1))
                .build();
    }

    private TenantBillingPolicy yearlyPolicy(long maintenanceFee) {
        return TenantBillingPolicy.builder()
                .tenantId(10L)
                .effectiveFromMonth(LocalDate.of(2026, 3, 1))
                .rentPrice(YEARLY_RENT)
                .maintenanceFee(maintenanceFee)
                .paymentDay(5)
                .rentBillingCycle(BillingCycle.ONE_TIME)
                .build();
    }
}
