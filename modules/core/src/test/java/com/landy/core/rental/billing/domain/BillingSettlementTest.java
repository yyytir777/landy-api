package com.landy.core.rental.billing.domain;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDate;
import java.time.YearMonth;
import java.util.List;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import com.landy.core.rental.tenant.domain.type.BillingCycle;
import com.landy.core.rental.tenant.domain.type.BillingTiming;
import com.landy.core.rental.tenant.domain.type.TenantCollectionStatus;

class BillingSettlementTest {

    private static final BillingContractPeriod CONTRACT = new BillingContractPeriod(LocalDate.of(2026, 1, 1), null);
    private static final BillingTerms MONTHLY =
            new BillingTerms(500_000L, 50_000L, 5, BillingTiming.PREPAID, BillingCycle.MONTHLY);
    private static final YearMonth SEPTEMBER = YearMonth.of(2026, 9);

    @Test
    @DisplayName("초과 납부는 청구액까지만, 부분 납부는 낸 만큼만 반영한다")
    void capsRecordedAmountAtTotalCharge() {
        BillingSettlement overpaid =
                BillingSettlement.of(CONTRACT, MONTHLY, SEPTEMBER, 600_000L, LocalDate.of(2026, 9, 12));
        BillingSettlement partial =
                BillingSettlement.of(CONTRACT, MONTHLY, SEPTEMBER, 200_000L, LocalDate.of(2026, 9, 12));

        assertThat(overpaid)
                .isEqualTo(new BillingSettlement(
                        500_000L,
                        50_000L,
                        550_000L,
                        550_000L,
                        0L,
                        LocalDate.of(2026, 9, 5),
                        TenantCollectionStatus.PAID));
        assertThat(partial.paidAmount()).isEqualTo(200_000L);
        assertThat(partial.remainingAmount()).isEqualTo(350_000L);
        assertThat(partial.status()).isEqualTo(TenantCollectionStatus.UNPAID);
        assertThat(partial.isBillable()).isTrue();
    }

    @ParameterizedTest
    @CsvSource({
        "2026-09-04,SCHEDULED", "2026-09-05,SCHEDULED", "2026-09-06,UNPAID",
        "2026-10-01,UNPAID", "2026-10-04,UNPAID", "2026-10-05,OVERDUE"
    })
    @DisplayName("납부일 당일까지 예정이며 다음 납부일 당일부터 장기로 판정한다")
    void determinesStatusFromDueDateAndAsOfDate(String asOfDate, TenantCollectionStatus expected) {
        BillingSettlement settlement =
                BillingSettlement.of(CONTRACT, MONTHLY, SEPTEMBER, 0L, LocalDate.parse(asOfDate));

        assertThat(settlement.status()).isEqualTo(expected);
    }

    @ParameterizedTest
    @CsvSource({"30,2026-09,2026-10-01", "1,2026-10,2026-10-31", "31,2026-01,2026-02-01"})
    @DisplayName("달이 바뀌어도 다음 납부 회차가 도래하기 전에는 미납을 유지한다")
    void keepsUnpaidBeforeNextInstallment(int paymentDay, String billingMonth, String asOfDate) {
        BillingTerms terms = new BillingTerms(500_000L, 0L, paymentDay, BillingTiming.PREPAID, BillingCycle.MONTHLY);
        BillingSettlement settlement =
                BillingSettlement.of(CONTRACT, terms, YearMonth.parse(billingMonth), 0L, LocalDate.parse(asOfDate));

        assertThat(settlement.status()).isEqualTo(TenantCollectionStatus.UNPAID);
    }

    @ParameterizedTest
    @CsvSource({
        "30,2026-09,2026-10-29,UNPAID", "30,2026-09,2026-10-30,OVERDUE",
        "1,2026-10,2026-10-31,UNPAID", "1,2026-10,2026-11-01,OVERDUE",
        "31,2026-01,2026-02-27,UNPAID", "31,2026-01,2026-02-28,OVERDUE",
        "31,2026-02,2026-03-30,UNPAID", "31,2026-02,2026-03-31,OVERDUE"
    })
    @DisplayName("월초와 월말 납부 모두 다음 달의 원래 납부일을 장기 경계로 사용한다")
    void usesNextPaymentDayWithoutMonthEndDrift(
            int paymentDay, String billingMonth, String asOfDate, TenantCollectionStatus expected) {
        BillingTerms terms = new BillingTerms(500_000L, 0L, paymentDay, BillingTiming.PREPAID, BillingCycle.MONTHLY);
        BillingSettlement settlement = BillingSettlement.of(
                CONTRACT, terms, YearMonth.parse(billingMonth), 100_000L, LocalDate.parse(asOfDate));

        assertThat(settlement.status()).isEqualTo(expected);
        assertThat(settlement.remainingAmount()).isEqualTo(400_000L);
    }

    @ParameterizedTest
    @CsvSource({"2026-11-29,UNPAID", "2026-11-30,OVERDUE"})
    @DisplayName("후불도 귀속월이 아닌 실제 다음 납부일 당일부터 장기다")
    void usesActualPostpaidNextDueDate(String asOfDate, TenantCollectionStatus expected) {
        BillingTerms terms = new BillingTerms(500_000L, 0L, 30, BillingTiming.POSTPAID, BillingCycle.MONTHLY);
        BillingSettlement settlement = BillingSettlement.of(CONTRACT, terms, SEPTEMBER, 0L, LocalDate.parse(asOfDate));

        assertThat(settlement.status()).isEqualTo(expected);
        assertThat(settlement.dueDate()).isEqualTo(LocalDate.of(2026, 10, 30));
    }

    @Test
    @DisplayName("다음 회차에 변경된 납부일로 장기 시작일을 판정한다")
    void usesEffectiveNextPolicyPaymentDay() {
        List<EffectiveBillingTerms> policies = List.of(
                new EffectiveBillingTerms(1L, LocalDate.of(2026, 1, 1), MONTHLY),
                new EffectiveBillingTerms(
                        2L,
                        LocalDate.of(2026, 10, 1),
                        new BillingTerms(500_000L, 0L, 20, BillingTiming.PREPAID, BillingCycle.MONTHLY)));

        assertThat(BillingSettlement.of(CONTRACT, policies, SEPTEMBER, 0L, LocalDate.of(2026, 10, 19))
                        .status())
                .isEqualTo(TenantCollectionStatus.UNPAID);
        assertThat(BillingSettlement.of(CONTRACT, policies, SEPTEMBER, 0L, LocalDate.of(2026, 10, 20))
                        .status())
                .isEqualTo(TenantCollectionStatus.OVERDUE);
    }

    @Test
    @DisplayName("종료 뒤 적용된 정책으로 기존 미납의 장기 시작일을 늦추지 않는다")
    void ignoresPoliciesEffectiveAfterContractEnded() {
        BillingContractPeriod ended = new BillingContractPeriod(LocalDate.of(2026, 1, 1), LocalDate.of(2026, 9, 30));
        List<EffectiveBillingTerms> policies = List.of(
                new EffectiveBillingTerms(1L, LocalDate.of(2026, 1, 1), MONTHLY),
                new EffectiveBillingTerms(
                        2L,
                        LocalDate.of(2026, 10, 1),
                        new BillingTerms(500_000L, 0L, 25, BillingTiming.PREPAID, BillingCycle.MONTHLY)));

        BillingSettlement settlement = BillingSettlement.of(ended, policies, SEPTEMBER, 0L, LocalDate.of(2026, 10, 5));

        assertThat(settlement.status()).isEqualTo(TenantCollectionStatus.OVERDUE);
    }

    @ParameterizedTest
    @CsvSource({"0,2027-09-04,UNPAID", "0,2027-09-05,OVERDUE", "50000,2026-10-05,OVERDUE"})
    @DisplayName("관리비 없는 연세는 다음 연세 납부일부터, 월 관리비가 있으면 다음 달부터 장기다")
    void usesActualYearlyChargeCycle(long maintenanceFee, String asOfDate, TenantCollectionStatus expected) {
        BillingContractPeriod contract = new BillingContractPeriod(LocalDate.of(2026, 9, 1), LocalDate.of(2027, 8, 31));
        BillingTerms terms =
                new BillingTerms(5_000_000L, maintenanceFee, 5, BillingTiming.PREPAID, BillingCycle.ONE_TIME);

        BillingSettlement settlement = BillingSettlement.of(contract, terms, SEPTEMBER, 0L, LocalDate.parse(asOfDate));

        assertThat(settlement.status()).isEqualTo(expected);
    }

    @Test
    @DisplayName("청구 라인이 없는 달은 청구액 0에 완납 상태이며 청구 대상이 아니다")
    void treatsMonthWithoutChargeLinesAsNotBillable() {
        BillingContractPeriod ended = new BillingContractPeriod(LocalDate.of(2026, 1, 1), LocalDate.of(2026, 8, 31));

        BillingSettlement settlement =
                BillingSettlement.of(ended, MONTHLY, SEPTEMBER, 300_000L, LocalDate.of(2026, 9, 12));

        assertThat(settlement.isBillable()).isFalse();
        assertThat(settlement.totalCharge()).isZero();
        assertThat(settlement.paidAmount()).isZero();
        assertThat(settlement.status()).isEqualTo(TenantCollectionStatus.PAID);
    }

    @Test
    @DisplayName("음수 납부액은 0으로 취급한다")
    void treatsNegativeRecordedAmountAsZero() {
        BillingSettlement settlement =
                BillingSettlement.of(CONTRACT, MONTHLY, SEPTEMBER, -1L, LocalDate.of(2026, 9, 12));

        assertThat(settlement.paidAmount()).isZero();
        assertThat(settlement.remainingAmount()).isEqualTo(550_000L);
    }
}
