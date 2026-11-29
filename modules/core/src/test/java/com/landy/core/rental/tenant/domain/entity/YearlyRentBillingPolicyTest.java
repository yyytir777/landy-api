package com.landy.core.rental.tenant.domain.entity;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.LocalDate;
import java.time.YearMonth;
import java.util.List;
import java.util.stream.IntStream;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import com.landy.core.fixture.TenantFixture;
import com.landy.core.rental.tenant.domain.type.BillingCycle;
import com.landy.core.rental.tenant.domain.type.BillingTiming;
import com.landy.core.rental.tenant.domain.type.ChargeLine;
import com.landy.core.rental.tenant.domain.type.ChargeType;

/** 계약 총액 일시납과 월별 관리비의 청구 라인 파생 규칙을 검증한다. */
class YearlyRentBillingPolicyTest {

    private static final long YEARLY_RENT = 10_000_000L;
    private static final long MAINTENANCE_FEE = 100_000L;

    @Test
    @DisplayName("일시납은 시작월에만 임대료가 청구되고 13개월차에도 관리비만 청구된다")
    void yearlyRentChargesOnlyInAnchorMonths() {
        Tenant tenant = yearlyTenant(LocalDate.of(2026, 3, 1), LocalDate.of(2028, 2, 29));
        TenantBillingPolicy policy = yearlyPolicy(MAINTENANCE_FEE);

        assertThat(policy.billableChargeLines(tenant, YearMonth.of(2026, 3)))
                .containsExactly(
                        new ChargeLine(ChargeType.RENT, YEARLY_RENT),
                        new ChargeLine(ChargeType.MAINTENANCE, MAINTENANCE_FEE));
        assertThat(policy.billableChargeLines(tenant, YearMonth.of(2026, 4)))
                .containsExactly(new ChargeLine(ChargeType.MAINTENANCE, MAINTENANCE_FEE));
        assertThat(policy.billableChargeLines(tenant, YearMonth.of(2027, 3)))
                .containsExactly(new ChargeLine(ChargeType.MAINTENANCE, MAINTENANCE_FEE));
    }

    @Test
    @DisplayName("올인클루시브 연세는 비앵커월에 청구 라인이 없다")
    void allInclusiveYearlyHasNoChargeInNonAnchorMonths() {
        Tenant tenant = yearlyTenant(LocalDate.of(2026, 3, 1), null);
        TenantBillingPolicy policy = yearlyPolicy(0L);

        assertThat(policy.getTotalChargeFor(tenant, YearMonth.of(2026, 3))).isEqualTo(YEARLY_RENT);
        assertThat(policy.billableChargeLines(tenant, YearMonth.of(2026, 4))).isEmpty();
        assertThat(policy.getTotalChargeFor(tenant, YearMonth.of(2026, 12))).isZero();
    }

    @Test
    @DisplayName("월중 시작 연세 계약은 납부일이 시작일보다 이르더라도 첫 달 임대료와 관리비 전액을 청구한다")
    void firstYearlyChargeSurvivesMidMonthStartWithEarlierPaymentDay() {
        // 납부일 3/5가 시작일 3/20보다 이르더라도 첫 회차의 관리비를 생략하거나 일할 계산하지 않는다.
        Tenant tenant = yearlyTenant(LocalDate.of(2026, 3, 20), null);
        TenantBillingPolicy policy = yearlyPolicy(MAINTENANCE_FEE);

        assertThat(policy.billableChargeLines(tenant, YearMonth.of(2026, 3)))
                .containsExactly(
                        new ChargeLine(ChargeType.RENT, YEARLY_RENT),
                        new ChargeLine(ChargeType.MAINTENANCE, MAINTENANCE_FEE));
    }

    @ParameterizedTest
    @CsvSource({
        "2026-03-20, 2026-11-19, 8, 5",
        "2026-03-20, 2027-01-19, 10, 25",
        "2026-03-20, 2027-03-19, 12, 5",
        "2026-03-20, 2027-03-19, 12, 25",
        "2026-03-20, 2027-05-19, 14, 5",
        "2026-03-20, 2028-03-19, 24, 5",
        "2026-03-20, 2028-03-19, 24, 31",
        "2024-02-29, 2025-02-28, 12, 5",
        "2024-02-29, 2026-02-28, 24, 5",
        "2026-01-31, 2027-01-30, 12, 31"
    })
    @DisplayName("일시납 임대료는 기간과 무관하게 한 번이며 관리비는 계약 개월 수만큼 청구한다")
    void yearlyMaintenanceHasExactlyOneChargePerContractMonth(
            LocalDate startDate, LocalDate endDate, int expectedMonths, int paymentDay) {
        Tenant tenant = yearlyTenant(startDate, endDate);
        TenantBillingPolicy policy = TenantBillingPolicy.builder()
                .tenantId(10L)
                .effectiveFromMonth(startDate)
                .rentPrice(YEARLY_RENT)
                .maintenanceFee(MAINTENANCE_FEE)
                .paymentDay(paymentDay)
                .rentBillingCycle(BillingCycle.ONE_TIME)
                .build();
        YearMonth firstMonth = YearMonth.from(startDate);

        List<ChargeLine> contractCharges = IntStream.range(0, expectedMonths)
                .mapToObj(firstMonth::plusMonths)
                .flatMap(month -> policy.billableChargeLines(tenant, month).stream())
                .toList();

        assertThat(contractCharges)
                .filteredOn(line -> line.chargeType() == ChargeType.MAINTENANCE)
                .hasSize(expectedMonths)
                .allSatisfy(line -> assertThat(line.amount()).isEqualTo(MAINTENANCE_FEE));
        assertThat(contractCharges)
                .filteredOn(line -> line.chargeType() == ChargeType.RENT)
                .hasSize(1)
                .allSatisfy(line -> assertThat(line.amount()).isEqualTo(YEARLY_RENT));
        assertThat(policy.getTotalChargeFor(tenant, firstMonth)).isEqualTo(YEARLY_RENT + MAINTENANCE_FEE);
        assertThat(policy.getTotalChargeFor(tenant, firstMonth.plusMonths(expectedMonths - 1L)))
                .isEqualTo(MAINTENANCE_FEE);
        if (expectedMonths > 12) {
            assertThat(policy.getTotalChargeFor(tenant, firstMonth.plusMonths(12)))
                    .isEqualTo(MAINTENANCE_FEE);
        }
        assertThat(policy.billableChargeLines(tenant, firstMonth.minusMonths(1)))
                .isEmpty();
        // 종료월의 납부일이 계약 안이어도 새 관리비 회차는 추가하지 않는다.
        assertThat(policy.billableChargeLines(tenant, firstMonth.plusMonths(expectedMonths)))
                .isEmpty();
        assertThat(policy.billableChargeLines(tenant, firstMonth.plusMonths(expectedMonths + 1L)))
                .isEmpty();
    }

    @Test
    @DisplayName("월세 관리비는 기존처럼 귀속월 납부 기준일이 계약 안인 달만 청구한다")
    void monthlyMaintenanceKeepsBillingReferenceDateBoundary() {
        Tenant tenant = TenantFixture.builder()
                .startDate(LocalDate.of(2026, 3, 20))
                .endDate(LocalDate.of(2027, 3, 19))
                .build();
        TenantBillingPolicy policy = TenantBillingPolicy.builder()
                .tenantId(10L)
                .effectiveFromMonth(tenant.getStartDate())
                .rentPrice(500_000L)
                .maintenanceFee(MAINTENANCE_FEE)
                .paymentDay(5)
                .rentBillingCycle(BillingCycle.MONTHLY)
                .build();

        assertThat(policy.billableChargeLines(tenant, YearMonth.of(2026, 3))).isEmpty();
        assertThat(policy.getTotalChargeFor(tenant, YearMonth.of(2027, 3))).isEqualTo(600_000L);
    }

    @Test
    @DisplayName("1년 계약은 연 회차가 정확히 한 번만 청구된다")
    void oneYearContractChargesExactlyOneYearlyRent() {
        Tenant tenant = yearlyTenant(LocalDate.of(2026, 3, 20), LocalDate.of(2027, 3, 19));
        TenantBillingPolicy policy = yearlyPolicy(0L);

        assertThat(policy.billableChargeLines(tenant, YearMonth.of(2026, 3)))
                .containsExactly(new ChargeLine(ChargeType.RENT, YEARLY_RENT));
        // 두 번째 기념일(2027-03-20)은 계약 종료일(2027-03-19) 밖이므로 회차가 발생하지 않는다.
        assertThat(policy.billableChargeLines(tenant, YearMonth.of(2027, 3))).isEmpty();
    }

    @Test
    @DisplayName("계약 기간이 2년이어도 임대료를 두 번째로 청구하지 않는다")
    void extendedContractDoesNotChargeSecondRent() {
        Tenant tenant = yearlyTenant(LocalDate.of(2026, 3, 20), LocalDate.of(2028, 3, 19));
        TenantBillingPolicy policy = yearlyPolicy(0L);

        assertThat(policy.billableChargeLines(tenant, YearMonth.of(2027, 3))).isEmpty();
    }

    @Test
    @DisplayName("2/29 시작 1년 계약도 기념일을 클램프해 연 회차가 한 번만 청구된다")
    void leapYearOneYearContractChargesExactlyOnce() {
        // plusMonths는 2024-02-29 + 12개월을 2025-02-28로 클램프한다. 보정 없이는 클램프된 기념일이
        // 계약 마지막 날(2025-02-28)과 일치해 두 번째 연 회차가 통째로 청구된다.
        Tenant tenant = yearlyTenant(LocalDate.of(2024, 2, 29), LocalDate.of(2025, 2, 28));
        TenantBillingPolicy policy = yearlyPolicy(0L);

        assertThat(policy.billableChargeLines(tenant, YearMonth.of(2024, 2)))
                .containsExactly(new ChargeLine(ChargeType.RENT, YEARLY_RENT));
        assertThat(policy.billableChargeLines(tenant, YearMonth.of(2025, 2))).isEmpty();
    }

    @Test
    @DisplayName("2/29 시작 장기 계약도 임대료 총액을 한 번만 청구한다")
    void leapYearExtendedContractDoesNotChargeSecondRent() {
        Tenant tenant = yearlyTenant(LocalDate.of(2024, 2, 29), LocalDate.of(2026, 2, 28));
        TenantBillingPolicy policy = yearlyPolicy(0L);

        assertThat(policy.billableChargeLines(tenant, YearMonth.of(2025, 2))).isEmpty();
    }

    @Test
    @DisplayName("첫 연 회차의 납부 예정일은 계약 시작일보다 앞서지 않도록 클램프된다")
    void firstYearlyDueDateClampsToContractStart() {
        Tenant tenant = yearlyTenant(LocalDate.of(2026, 3, 20), null);
        TenantBillingPolicy policy = yearlyPolicy(0L);

        // 첫 회차: 귀속월 납부일(3/5)이 계약 시작(3/20) 전이므로 시작일로 클램프된다.
        assertThat(policy.calculateDueDate(tenant, YearMonth.of(2026, 3))).isEqualTo(LocalDate.of(2026, 3, 20));
        // 경과 상태의 날짜 계산은 이후 연도에 시작일 보정을 반복하지 않는다. 새 임대료 청구는 없다.
        assertThat(policy.calculateDueDate(tenant, YearMonth.of(2027, 3))).isEqualTo(LocalDate.of(2027, 3, 5));
    }

    @Test
    @DisplayName("연 주기 후불 조합의 납부 예정일 계산은 즉시 실패한다")
    void postpaidYearlyDueDateCalculationFails() {
        // 생성 검증·DB CHECK가 막는 조합이지만, 뚫렸을 때 조용한 알림 누락 대신 즉시 실패해야 한다.
        TenantBillingPolicy policy = TenantBillingPolicy.builder()
                .tenantId(10L)
                .effectiveFromMonth(LocalDate.of(2026, 3, 1))
                .rentPrice(YEARLY_RENT)
                .maintenanceFee(0L)
                .paymentDay(5)
                .billingTiming(BillingTiming.POSTPAID)
                .rentBillingCycle(BillingCycle.ONE_TIME)
                .build();

        assertThatThrownBy(() -> policy.calculateDueDate(YearMonth.of(2026, 3)))
                .isInstanceOf(IllegalStateException.class);
    }

    private Tenant yearlyTenant(LocalDate startDate, LocalDate endDate) {
        return TenantFixture.builder()
                .tenantId(10L)
                .rentPrice(YEARLY_RENT)
                .paymentDay(5)
                .rentBillingCycle(BillingCycle.ONE_TIME)
                .startDate(startDate)
                .endDate(endDate != null ? endDate : startDate.plusYears(1).minusDays(1))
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
