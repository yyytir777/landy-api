package com.landy.admin.domain.billing;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.LocalDate;
import java.time.YearMonth;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import com.landy.admin.domain.type.AdminBillingTiming;
import com.landy.admin.domain.type.AdminPaymentSource;
import com.landy.admin.domain.type.AdminRentChargeFrequency;
import com.landy.admin.global.exception.AdminErrorCode;
import com.landy.admin.global.exception.AdminException;

/**
 * 관리자 계약 등록의 초기 납부 이력 계산 예시다. 같은 입력에서 사용자 경로와 같은 초안을 내는지는 core 데이터 계약 테스트의 시나리오
 * 대조가 넓게 확인하고, 여기서는 규칙의 대표 경계를 고정한다.
 */
class AdminInitialPaymentHistoryTest {

    @Test
    void historyIsBoundedToTheLatestMonthsAndOnlyIncludesPastDueMonths() {
        List<AdminPaymentDraft> drafts = AdminInitialPaymentHistory.calculate(
                new AdminBillingContractPeriod(LocalDate.of(2010, 1, 1), null),
                List.of(terms(null, LocalDate.of(2010, 1, 1), 100_000L, 0L, 5, AdminRentChargeFrequency.MONTHLY)),
                LocalDate.of(2026, 9, 5),
                120);

        // 이번 달 5일 회차는 오늘이 납부일이라 아직 지난 회차가 아니다.
        assertThat(drafts).hasSize(119);
        assertThat(drafts.getFirst().billingMonth()).isEqualTo(YearMonth.of(2016, 10));
        assertThat(drafts.getLast().billingMonth()).isEqualTo(YearMonth.of(2026, 8));
        assertThat(drafts).extracting(AdminPaymentDraft::paymentSource).containsOnly(AdminPaymentSource.INITIALIZED);
    }

    @Test
    void usesEachMonthsChargesAndSkipsZeroChargeMonths() {
        List<AdminPaymentDraft> drafts = AdminInitialPaymentHistory.calculate(
                new AdminBillingContractPeriod(LocalDate.of(2026, 7, 1), null),
                List.of(
                        terms(1L, LocalDate.of(2026, 7, 1), 0L, 0L, 5, AdminRentChargeFrequency.MONTHLY),
                        terms(2L, LocalDate.of(2026, 8, 1), 0L, 50_000L, 5, AdminRentChargeFrequency.MONTHLY),
                        terms(3L, LocalDate.of(2026, 9, 1), 500_000L, 0L, 5, AdminRentChargeFrequency.MONTHLY)),
                LocalDate.of(2026, 9, 16),
                120);

        assertThat(drafts)
                .containsExactly(
                        new AdminPaymentDraft(
                                YearMonth.of(2026, 8),
                                LocalDate.of(2026, 8, 5),
                                50_000L,
                                0L,
                                50_000L,
                                AdminPaymentSource.INITIALIZED),
                        new AdminPaymentDraft(
                                YearMonth.of(2026, 9),
                                LocalDate.of(2026, 9, 5),
                                500_000L,
                                500_000L,
                                0L,
                                AdminPaymentSource.INITIALIZED));
    }

    @Test
    void samePolicyMonthPrefersTheStoredPolicyOverTheContractDefault() {
        List<AdminPaymentDraft> drafts = AdminInitialPaymentHistory.calculate(
                new AdminBillingContractPeriod(LocalDate.of(2026, 8, 1), null),
                List.of(
                        terms(null, LocalDate.of(2026, 8, 1), 100_000L, 0L, 5, AdminRentChargeFrequency.MONTHLY),
                        terms(9L, LocalDate.of(2026, 8, 1), 300_000L, 20_000L, 5, AdminRentChargeFrequency.MONTHLY)),
                LocalDate.of(2026, 9, 1),
                120);

        assertThat(drafts).singleElement().satisfies(draft -> {
            assertThat(draft.amount()).isEqualTo(320_000L);
            assertThat(draft.rentAmount()).isEqualTo(300_000L);
            assertThat(draft.maintenanceAmount()).isEqualTo(20_000L);
        });
    }

    @ParameterizedTest
    @CsvSource({"2026-03-15, 2027-03-14, 1", "2026-03-15, 2027-05-14, 1"})
    void oneTimeContractBillsRentOnceAndMaintenanceMonthly(LocalDate start, LocalDate end, int rentCount) {
        List<AdminPaymentDraft> drafts = AdminInitialPaymentHistory.calculate(
                new AdminBillingContractPeriod(start, end),
                List.of(terms(
                        null, start.withDayOfMonth(1), 6_000_000L, 50_000L, 1, AdminRentChargeFrequency.ONE_TIME)),
                LocalDate.of(2027, 4, 2),
                120);

        // 첫 회차 납부일(3/1)은 계약 시작일보다 이르므로 시작일로 끌어올린다.
        assertThat(drafts.getFirst().paidAt()).isEqualTo(start);
        assertThat(drafts.stream().filter(draft -> draft.rentAmount() > 0)).hasSize(rentCount);
        assertThat(drafts)
                .allSatisfy(draft -> assertThat(draft.maintenanceAmount()).isEqualTo(50_000L));
    }

    @Test
    void fourteenMonthPrepaymentHasOneRentChargeAndFourteenMaintenanceCharges() {
        List<AdminPaymentDraft> drafts = AdminInitialPaymentHistory.calculate(
                new AdminBillingContractPeriod(LocalDate.of(2026, 3, 20), LocalDate.of(2027, 5, 19)),
                List.of(terms(
                        null, LocalDate.of(2026, 3, 1), 8_000_000L, 50_000L, 5, AdminRentChargeFrequency.ONE_TIME)),
                LocalDate.of(2027, 6, 1),
                120);
        assertThat(drafts).hasSize(14);
        assertThat(drafts.stream().filter(draft -> draft.rentAmount() > 0)).hasSize(1);
        assertThat(drafts.getFirst().amount()).isEqualTo(8_050_000L);
        assertThat(drafts.get(12).amount()).isEqualTo(50_000L);
    }

    @Test
    void nonPositiveLimitCreatesNothing() {
        assertThat(AdminInitialPaymentHistory.calculate(
                        new AdminBillingContractPeriod(LocalDate.of(2020, 1, 1), null),
                        List.of(terms(null, LocalDate.of(2020, 1, 1), 1L, 0L, 1, AdminRentChargeFrequency.MONTHLY)),
                        LocalDate.of(2026, 1, 2),
                        0))
                .isEmpty();
    }

    @Test
    void allocationWithoutAnyChargeLineIsNotBillable() {
        assertThatThrownBy(() -> AdminPaymentAllocation.allocate(1L, List.of()))
                .isInstanceOf(AdminException.class)
                .extracting("errorCode")
                .isEqualTo(AdminErrorCode.PAYMENT_NOT_BILLABLE);
        assertThat(AdminPaymentAllocation.allocate(
                        30_000L, List.of(new AdminChargeLine(AdminChargeType.RENT, 500_000L), maintenance(50_000L))))
                .isEqualTo(new AdminPaymentAllocation(0L, 30_000L));
        assertThat(AdminPaymentAllocation.allocate(70_000L, List.of(maintenance(50_000L))))
                .isEqualTo(new AdminPaymentAllocation(0L, 70_000L));
    }

    private static AdminChargeLine maintenance(long amount) {
        return new AdminChargeLine(AdminChargeType.MAINTENANCE, amount);
    }

    private static AdminEffectiveBillingTerms terms(
            Long policyId,
            LocalDate month,
            long rent,
            long maintenance,
            int paymentDay,
            AdminRentChargeFrequency cycle) {
        return new AdminEffectiveBillingTerms(
                policyId,
                month,
                new AdminBillingTerms(rent, maintenance, paymentDay, AdminBillingTiming.PREPAID, cycle));
    }
}
