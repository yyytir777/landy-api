package com.landy.core.rental.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.YearMonth;
import java.time.ZoneId;
import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

import com.landy.core.fixture.PaymentFixture;
import com.landy.core.fixture.PropertyFixture;
import com.landy.core.fixture.TenantFixture;
import com.landy.core.rental.expense.application.readmodel.DailyExpenseTotal;
import com.landy.core.rental.expense.domain.type.ExpenseCategory;
import com.landy.core.rental.expense.implementation.ExpenseEntryReader;
import com.landy.core.rental.implementation.RentalSummaryReader;
import com.landy.core.rental.payment.domain.entity.Payment;
import com.landy.core.rental.payment.infra.persistence.PaymentRepository;
import com.landy.core.rental.property.infra.persistence.PropertyRepository;
import com.landy.core.rental.tenant.domain.entity.Tenant;
import com.landy.core.rental.tenant.domain.entity.TenantBillingPolicy;
import com.landy.core.rental.tenant.domain.type.BillingCycle;
import com.landy.core.rental.tenant.domain.type.BillingTiming;
import com.landy.core.rental.tenant.implementation.TenantBillingDataLoader;
import com.landy.core.rental.tenant.infra.persistence.TenantBillingPolicyRepository;
import com.landy.core.rental.tenant.infra.persistence.TenantRepository;
import com.landy.usecases.global.exception.BusinessException;
import com.landy.usecases.global.exception.ErrorCode;
import com.landy.usecases.rental.application.dto.RentalSummaryResponse;
import com.landy.usecases.rental.application.dto.RentalSummaryResponse.Change;
import com.landy.usecases.rental.application.dto.RentalSummaryResponse.ChangeType;
import com.landy.usecases.rental.application.dto.RentalSummaryResponse.ComparisonType;
import com.landy.usecases.rental.application.dto.RentalSummaryResponse.IncomeSummary;
import com.landy.usecases.rental.application.dto.RentalSummaryResponse.TrendPoint;
import com.landy.usecases.rental.expense.application.type.ExternalExpenseCategory;

@ExtendWith(MockitoExtension.class)
class RentalQueryServiceTest {

    private static final ZoneId SEOUL = ZoneId.of("Asia/Seoul");
    private static final Long USER_ID = 1L;
    private static final YearMonth SEPTEMBER = YearMonth.of(2026, 9);
    private static final LocalDate SEPTEMBER_12 = LocalDate.of(2026, 9, 12);

    @Mock
    private TenantRepository tenantRepository;

    @Mock
    private TenantBillingPolicyRepository billingPolicyRepository;

    @Mock
    private PaymentRepository paymentRepository;

    @Mock
    private ExpenseEntryReader expenseRepository;

    @Mock
    private PropertyRepository propertyRepository;

    @Test
    @DisplayName("선납 완납은 완료로 세고, 잔액이 있는 회차는 납부일 이후에만 미납으로 센다")
    void countsPrepaidCompletionAndOnlyPastDueBalancesAsUnpaid() {
        Tenant scheduled = tenant(10L, "2026-08-01", 500_000L, 25);
        Tenant unpaid = tenant(11L, "2026-08-01", 500_000L, 5);
        Tenant paid = tenant(12L, "2026-08-01", 500_000L, 25);
        givenLedger(
                SEPTEMBER,
                SEPTEMBER_12,
                List.of(scheduled, unpaid, paid),
                List.of(),
                List.of(payment(12L, "2026-09", 500_000L, "2026-09-03")),
                List.of());

        RentalSummaryResponse response = rentalSummaryReader("2026-09-12").getSummary(USER_ID, SEPTEMBER, null, 6);

        assertThat(response.current().income()).isEqualTo(new IncomeSummary(500_000L, 1L, 1L, 500_000L, 500_000L, 0L));
        assertThat(response.current().paymentAsOfDate()).isEqualTo(SEPTEMBER_12);
        assertThat(response.current().to()).isEqualTo(SEPTEMBER_12);
    }

    @Test
    @DisplayName("부분 납부는 낸 만큼, 초과 납부는 청구액까지만 수입에 반영한다")
    void appliesSharedCapToPartialAndOverpayment() {
        Tenant partial = tenant(10L, "2026-08-01", 500_000L, 5);
        Tenant overpaid = tenant(11L, "2026-08-01", 500_000L, 5);
        givenLedger(
                SEPTEMBER,
                SEPTEMBER_12,
                List.of(partial, overpaid),
                List.of(),
                List.of(
                        payment(10L, "2026-09", 200_000L, "2026-09-01"),
                        payment(11L, "2026-09", 600_000L, "2026-08-28")),
                List.of());

        RentalSummaryResponse response = rentalSummaryReader("2026-09-12").getSummary(USER_ID, SEPTEMBER, null, 6);

        assertThat(response.current().income()).isEqualTo(new IncomeSummary(700_000L, 1L, 1L, 0L, 300_000L, 0L));
    }

    @ParameterizedTest
    @CsvSource({
        "PREPAID,2026-09-05,200000,0,0",
        "PREPAID,2026-09-06,0,200000,0",
        "PREPAID,2026-10-01,0,200000,0",
        "PREPAID,2026-10-05,0,0,200000",
        "POSTPAID,2026-10-05,200000,0,0",
        "POSTPAID,2026-10-06,0,200000,0",
        "POSTPAID,2026-11-01,0,200000,0",
        "POSTPAID,2026-11-05,0,0,200000"
    })
    @DisplayName("부분 납부 잔액은 납부 예정일 당일까지 예정, 이후 미납, 다음 납부일 당일부터 장기로 분류한다")
    void splitsPartialBalanceByDueDateWithoutCarryingEarlierMonths(
            BillingTiming timing, String today, long scheduledAmount, long unpaidAmount, long overdueAmount) {
        Tenant tenant = TenantFixture.builder()
                .tenantId(10L)
                .userId(USER_ID)
                .startDate(LocalDate.of(2026, 8, 1))
                .rentPrice(500_000L)
                .maintenanceFee(0L)
                .paymentDay(5)
                .billingTiming(timing)
                .build();
        LocalDate asOfDate = LocalDate.parse(today);
        LocalDate expenseTo = YearMonth.from(asOfDate).equals(SEPTEMBER) ? asOfDate : SEPTEMBER.atEndOfMonth();
        givenLedger(
                SEPTEMBER,
                expenseTo,
                List.of(tenant),
                List.of(),
                List.of(
                        payment(10L, "2026-08", 400_000L, "2026-08-05"),
                        payment(10L, "2026-09", 300_000L, "2026-09-01")),
                List.of());

        RentalSummaryResponse response = rentalSummaryReader(today).getSummary(USER_ID, SEPTEMBER, null, 6);

        IncomeSummary income = response.current().income();
        assertThat(income)
                .isEqualTo(new IncomeSummary(
                        300_000L, 0L, scheduledAmount > 0L ? 0L : 1L, scheduledAmount, unpaidAmount, overdueAmount));
        // 8월 잔액 10만 원은 이월하지 않으며 9월 파이 차트는 9월 청구액 50만 원과 일치한다.
        assertThat(income.amount() + income.scheduledAmount() + income.unpaidAmount() + income.overdueAmount())
                .isEqualTo(500_000L);
    }

    @ParameterizedTest
    @CsvSource({"500000,-200000", "300000,0", "0,300000"})
    @DisplayName("부분 납부 회차도 전월 수입과 비교하므로 미수납 잔액이 같아도 증감은 감소·동일·증가할 수 있다")
    void comparesPartialPaymentWithPreviousIncome(long previousAmount, long expectedImpact) {
        Tenant tenant = tenant(10L, "2026-08-01", 500_000L, 5);
        Payment currentPayment = payment(10L, "2026-09", 300_000L, "2026-09-10");
        List<Payment> payments = previousAmount == 0L
                ? List.of(currentPayment)
                : List.of(currentPayment, payment(10L, "2026-08", previousAmount, "2026-08-10"));
        givenLedger(SEPTEMBER, SEPTEMBER_12, List.of(tenant), List.of(), payments, List.of());

        RentalSummaryResponse response = rentalSummaryReader("2026-09-12").getSummary(USER_ID, SEPTEMBER, null, 6);

        assertThat(response.current().income()).isEqualTo(new IncomeSummary(300_000L, 0L, 1L, 0L, 200_000L, 0L));
        assertThat(response.comparison().previous().income().amount()).isEqualTo(previousAmount);
        assertThat(response.comparison().incomeImpactAmount()).isEqualTo(expectedImpact);
        assertThat(response.comparison().netChangeAmount()).isEqualTo(expectedImpact);
        if (expectedImpact == 0L) {
            assertThat(response.comparison().changes()).isEmpty();
        } else {
            assertThat(response.comparison().changes())
                    .containsExactly(new Change(ChangeType.INCOME, null, previousAmount, 300_000L, expectedImpact));
        }
    }

    @Test
    @DisplayName("전월 동일 기간 비교는 비교 종료일 이후의 납부를 제외하고, 추이는 원래 귀속월에 반영한다")
    void excludesPaymentsAfterComparisonCutoffButKeepsThemInTrend() {
        Tenant tenant = tenant(10L, "2026-08-01", 500_000L, 5);
        givenLedger(
                SEPTEMBER,
                SEPTEMBER_12,
                List.of(tenant),
                List.of(),
                List.of(payment(10L, "2026-08", 500_000L, "2026-09-05")),
                List.of());

        RentalSummaryResponse response = rentalSummaryReader("2026-09-12").getSummary(USER_ID, SEPTEMBER, null, 6);

        assertThat(response.comparison().type()).isEqualTo(ComparisonType.SAME_PERIOD);
        assertThat(response.comparison().previous().to()).isEqualTo(LocalDate.of(2026, 8, 12));
        assertThat(response.comparison().previous().paymentAsOfDate()).isEqualTo(LocalDate.of(2026, 8, 12));
        assertThat(response.comparison().previous().income())
                .isEqualTo(new IncomeSummary(0L, 0L, 1L, 0L, 500_000L, 0L));
        assertThat(response.current().income()).isEqualTo(new IncomeSummary(0L, 0L, 1L, 0L, 500_000L, 0L));
        assertThat(response.comparison().changes()).isEmpty();
        assertThat(response.trend())
                .extracting(TrendPoint::month)
                .containsExactly(
                        YearMonth.of(2026, 4),
                        YearMonth.of(2026, 5),
                        YearMonth.of(2026, 6),
                        YearMonth.of(2026, 7),
                        YearMonth.of(2026, 8),
                        SEPTEMBER);
        assertThat(response.trend().get(4).incomeAmount()).isEqualTo(500_000L);
    }

    @Test
    @DisplayName("삭제된 계약은 보존 납부가 있는 회차만 당시 정책으로 집계하고 새 미납 회차를 만들지 않는다")
    void restoresDeletedContractOnlyForMonthsWithPreservedPayments() {
        LocalDateTime deletedAt = LocalDateTime.of(2026, 9, 10, 9, 0);
        Tenant deleted = TenantFixture.builder()
                .tenantId(10L)
                .userId(USER_ID)
                .startDate(LocalDate.of(2026, 8, 1))
                .rentPrice(200_000L)
                .maintenanceFee(0L)
                .paymentDay(5)
                .deletedAt(deletedAt)
                .build();
        // 이전 버전이 계약과 함께 soft delete한 정책은 이력 조회가 돌려주며 당시 청구액으로 계산한다.
        TenantBillingPolicy legacyDeletedPolicy = policy(10L, 1L, "2026-08", 100_000L, deletedAt);
        givenLedger(
                SEPTEMBER,
                SEPTEMBER_12,
                List.of(deleted),
                List.of(legacyDeletedPolicy),
                List.of(payment(10L, "2026-08", 100_000L, "2026-08-05")),
                List.of());

        RentalSummaryResponse response = rentalSummaryReader("2026-09-12").getSummary(USER_ID, SEPTEMBER, null, 6);

        assertThat(response.current().income()).isEqualTo(new IncomeSummary(0L, 0L, 0L, 0L, 0L, 0L));
        assertThat(response.trend().get(4).incomeAmount()).isEqualTo(100_000L);
        verify(billingPolicyRepository).findAllByTenantIdInAndDeletedAtIsNull(List.of(10L));
    }

    @Test
    @DisplayName("전월 비교의 변화 목록은 영향 절댓값 순이고 합은 순수익 변화와 일치한다")
    void reconcilesChangesWithNetChangeAndOrdersByImpact() {
        Tenant tenant = tenant(10L, "2026-04-01", 4_810_000L, 5);
        givenLedger(
                SEPTEMBER,
                SEPTEMBER_12,
                List.of(tenant),
                List.of(policy(10L, 1L, "2026-08", 5_000_000L, null), policy(10L, 2L, "2026-09", 4_810_000L, null)),
                List.of(
                        payment(10L, "2026-08", 5_000_000L, "2026-08-10"),
                        payment(10L, "2026-09", 4_810_000L, "2026-09-10")),
                List.of(
                        expense("2026-08-10", ExpenseCategory.REPAIR_MAINTENANCE, 300_000L),
                        expense("2026-08-10", ExpenseCategory.UTILITIES, 400_000L),
                        expense("2026-08-10", ExpenseCategory.OTHER, 340_000L),
                        expense("2026-08-10", ExpenseCategory.CLEANING, 300_000L),
                        // 비교 종료일 이후의 전월 지출은 월 추이에만 포함된다.
                        expense("2026-08-20", ExpenseCategory.OTHER, 10_000L),
                        expense("2026-09-10", ExpenseCategory.REPAIR_MAINTENANCE, 480_000L),
                        expense("2026-09-10", ExpenseCategory.UTILITIES, 450_000L),
                        expense("2026-09-10", ExpenseCategory.OTHER, 380_000L),
                        expense("2026-09-10", ExpenseCategory.CLEANING, 260_000L)));

        RentalSummaryResponse response = rentalSummaryReader("2026-09-12").getSummary(USER_ID, SEPTEMBER, null, 6);

        assertThat(response.current().netAmount()).isEqualTo(3_240_000L);
        assertThat(response.comparison().previous().netAmount()).isEqualTo(3_660_000L);
        assertThat(response.comparison().incomeImpactAmount()).isEqualTo(-190_000L);
        assertThat(response.comparison().expenseImpactAmount()).isEqualTo(-230_000L);
        assertThat(response.comparison().netChangeAmount()).isEqualTo(-420_000L);
        assertThat(response.comparison().changes())
                .extracting(Change::type, Change::category, Change::impactAmount)
                .containsExactly(
                        org.assertj.core.groups.Tuple.tuple(ChangeType.INCOME, null, -190_000L),
                        org.assertj.core.groups.Tuple.tuple(
                                ChangeType.EXPENSE, ExternalExpenseCategory.REPAIR_MAINTENANCE, -180_000L),
                        org.assertj.core.groups.Tuple.tuple(
                                ChangeType.EXPENSE, ExternalExpenseCategory.UTILITIES, -50_000L),
                        org.assertj.core.groups.Tuple.tuple(
                                ChangeType.EXPENSE, ExternalExpenseCategory.CLEANING, 40_000L),
                        org.assertj.core.groups.Tuple.tuple(
                                ChangeType.EXPENSE, ExternalExpenseCategory.OTHER, -40_000L));
        assertThat(response.comparison().changes().stream()
                        .mapToLong(Change::impactAmount)
                        .sum())
                .isEqualTo(response.comparison().netChangeAmount());
        assertThat(response.trend().get(4).expenseAmount()).isEqualTo(1_350_000L);
    }

    @Test
    @DisplayName("후불은 귀속월에 합산하되 다음 달 납부일 전까지 예정이고, 연세는 관리비 회차를 매월 만든다")
    void usesBillingMonthForPostpaidAndMonthlyMaintenanceForYearly() {
        Tenant postpaid = TenantFixture.builder()
                .tenantId(10L)
                .userId(USER_ID)
                .startDate(LocalDate.of(2026, 8, 1))
                .rentPrice(500_000L)
                .maintenanceFee(0L)
                .paymentDay(5)
                .billingTiming(BillingTiming.POSTPAID)
                .build();
        Tenant yearly = TenantFixture.builder()
                .tenantId(11L)
                .userId(USER_ID)
                .startDate(LocalDate.of(2026, 8, 1))
                .rentPrice(6_000_000L)
                .maintenanceFee(50_000L)
                .paymentDay(5)
                .rentBillingCycle(BillingCycle.ONE_TIME)
                .build();
        givenLedger(
                SEPTEMBER,
                SEPTEMBER_12,
                List.of(postpaid, yearly),
                List.of(),
                List.of(
                        payment(10L, "2026-08", 500_000L, "2026-09-05"),
                        payment(11L, "2026-08", 6_050_000L, "2026-08-01"),
                        payment(11L, "2026-09", 50_000L, "2026-09-01")),
                List.of());

        RentalSummaryResponse response = rentalSummaryReader("2026-09-12").getSummary(USER_ID, SEPTEMBER, null, 6);

        assertThat(response.current().income()).isEqualTo(new IncomeSummary(50_000L, 1L, 0L, 500_000L, 0L, 0L));
        assertThat(response.trend().get(4).incomeAmount()).isEqualTo(6_550_000L);
    }

    @ParameterizedTest
    @CsvSource({"2024-03-31,2024-02-29", "2025-03-31,2025-02-28"})
    @DisplayName("전월에 같은 일자가 없으면 비교 종료일과 납부 판정일을 전월 말일로 보정한다")
    void clampsPreviousComparisonToMonthEnd(String today, String previousEnd) {
        YearMonth month = YearMonth.parse(today.substring(0, 7));
        givenLedger(month, LocalDate.parse(today), List.of(), List.of(), List.of(), List.of());

        RentalSummaryResponse response = rentalSummaryReader(today).getSummary(USER_ID, month, null, 6);

        assertThat(response.comparison().type()).isEqualTo(ComparisonType.SAME_PERIOD);
        assertThat(response.comparison().previous().to()).isEqualTo(LocalDate.parse(previousEnd));
        assertThat(response.comparison().previous().paymentAsOfDate()).isEqualTo(LocalDate.parse(previousEnd));
        assertThat(response.trend()).hasSize(6);
        verifyNoInteractions(billingPolicyRepository, paymentRepository);
    }

    @Test
    @DisplayName("과거 달은 말일까지 집계하고 전월 전체와 오늘 기준 납부 상태로 비교한다")
    void comparesPastMonthWithWholePreviousMonthAsOfToday() {
        Tenant tenant = tenant(10L, "2026-06-01", 500_000L, 5);
        YearMonth august = YearMonth.of(2026, 8);
        givenLedger(
                august,
                LocalDate.of(2026, 8, 31),
                List.of(tenant),
                List.of(),
                List.of(payment(10L, "2026-07", 500_000L, "2026-08-20")),
                List.of());

        RentalSummaryResponse response = rentalSummaryReader("2026-09-12").getSummary(USER_ID, august, null, 6);

        assertThat(response.current().to()).isEqualTo(LocalDate.of(2026, 8, 31));
        assertThat(response.current().paymentAsOfDate()).isEqualTo(SEPTEMBER_12);
        assertThat(response.current().income()).isEqualTo(new IncomeSummary(0L, 0L, 1L, 0L, 0L, 500_000L));
        assertThat(response.comparison().type()).isEqualTo(ComparisonType.PREVIOUS_MONTH);
        assertThat(response.comparison().previous().to()).isEqualTo(LocalDate.of(2026, 7, 31));
        assertThat(response.comparison().previous().income())
                .isEqualTo(new IncomeSummary(500_000L, 1L, 0L, 0L, 0L, 0L));
    }

    @Test
    @DisplayName("미래 달은 어떤 저장소도 읽기 전에 거부한다")
    void rejectsFutureMonthBeforeReadingAnything() {
        assertThatThrownBy(() -> rentalSummaryReader("2026-09-12").getSummary(USER_ID, YearMonth.of(2026, 10), null, 6))
                .isInstanceOfSatisfying(
                        BusinessException.class,
                        exception -> assertThat(exception.getErrorCode()).isEqualTo(ErrorCode.RENTAL_MONTH_INVALID));
        verifyNoInteractions(
                tenantRepository, billingPolicyRepository, paymentRepository, expenseRepository, propertyRepository);
    }

    @ParameterizedTest
    @CsvSource({"6,2026-05", "12,2025-11", "24,2024-11"})
    void returnsRequestedTrendWindow(int trendMonths, String firstMonth) {
        YearMonth october = YearMonth.of(2026, 10);
        givenLedger(october, LocalDate.of(2026, 10, 27), List.of(), List.of(), List.of(), List.of(), trendMonths);

        RentalSummaryResponse response =
                rentalSummaryReader("2026-10-27").getSummary(USER_ID, october, null, trendMonths);

        assertThat(response.trend()).hasSize(trendMonths);
        assertThat(response.trend().getFirst().month()).isEqualTo(YearMonth.parse(firstMonth));
        assertThat(response.trend().getLast().month()).isEqualTo(october);
        for (int index = 1; index < response.trend().size(); index++) {
            assertThat(response.trend().get(index).month())
                    .isEqualTo(response.trend().get(index - 1).month().plusMonths(1));
        }
        assertThat(response.trend()).allSatisfy(point -> {
            assertThat(point.incomeAmount()).isZero();
            assertThat(point.expenseAmount()).isZero();
            assertThat(point.netAmount()).isZero();
        });
    }

    @ParameterizedTest
    @ValueSource(strings = {"2026-10", "2026-09"})
    void trendLengthDoesNotChangeCurrentOrComparison(String selectedMonth) {
        YearMonth month = YearMonth.parse(selectedMonth);
        LocalDate expenseTo = selectedMonth.equals("2026-10") ? LocalDate.of(2026, 10, 27) : month.atEndOfMonth();
        Tenant tenant = tenant(10L, "2024-10-01", 500_000L, 5);
        List<Payment> payments = List.of(
                payment(10L, "2026-08", 100_000L, "2026-08-10"),
                payment(10L, "2026-09", 300_000L, "2026-09-28"),
                payment(10L, "2026-10", 400_000L, "2026-10-03"));
        List<DailyExpenseTotal> expenses = List.of(
                expense("2026-08-10", ExpenseCategory.OTHER, 100L),
                expense("2026-09-10", ExpenseCategory.OTHER, 200L),
                expense("2026-09-28", ExpenseCategory.OTHER, 300L),
                expense("2026-10-10", ExpenseCategory.OTHER, 400L));
        RentalSummaryResponse sixMonths = null;
        for (int trendMonths : new int[] {6, 12, 24}) {
            givenLedger(month, expenseTo, List.of(tenant), List.of(), payments, expenses, trendMonths);
            RentalSummaryResponse response =
                    rentalSummaryReader("2026-10-27").getSummary(USER_ID, month, null, trendMonths);
            if (sixMonths == null) {
                sixMonths = response;
            } else {
                assertThat(response.current()).isEqualTo(sixMonths.current());
                assertThat(response.comparison()).isEqualTo(sixMonths.comparison());
                assertThat(response.calculatedAt()).isEqualTo(sixMonths.calculatedAt());
            }
        }
    }

    @ParameterizedTest
    @ValueSource(ints = {0, 5, 7, 13, 25})
    void rejectsUnsupportedTrendMonthsBeforeReadingData(int trendMonths) {
        assertThatThrownBy(() ->
                        rentalSummaryReader("2026-10-27").getSummary(USER_ID, YearMonth.of(2026, 10), 1L, trendMonths))
                .isInstanceOfSatisfying(
                        BusinessException.class,
                        exception -> assertThat(exception.getErrorCode()).isEqualTo(ErrorCode.QUERY_PARAM_INVALID));
        verifyNoInteractions(
                tenantRepository, billingPolicyRepository, paymentRepository, expenseRepository, propertyRepository);
    }

    @Test
    @DisplayName("건물 필터는 타인·미존재 건물을 거부하고 삭제된 본인 건물은 허용한다")
    void validatesPropertyOwnershipAndAllowsDeletedOwnProperty() {
        given(propertyRepository.findById(5L))
                .willReturn(Optional.of(
                        PropertyFixture.builder().propertyId(5L).userId(9L).build()));
        given(propertyRepository.findById(6L)).willReturn(Optional.empty());
        given(propertyRepository.findById(7L))
                .willReturn(Optional.of(PropertyFixture.builder()
                        .propertyId(7L)
                        .userId(USER_ID)
                        .deletedAt(LocalDateTime.of(2026, 9, 1, 9, 0))
                        .build()));
        given(tenantRepository.findForRentalSummary(USER_ID, 7L, LocalDate.of(2026, 4, 1), LocalDate.of(2026, 9, 30)))
                .willReturn(List.of());
        given(expenseRepository.getDailyTotals(USER_ID, 7L, LocalDate.of(2026, 4, 1), SEPTEMBER_12))
                .willReturn(List.of());

        assertThatThrownBy(() -> rentalSummaryReader("2026-09-12").getSummary(USER_ID, SEPTEMBER, 5L, 6))
                .isInstanceOfSatisfying(
                        BusinessException.class,
                        exception -> assertThat(exception.getErrorCode()).isEqualTo(ErrorCode.PROPERTY_FORBIDDEN));
        assertThatThrownBy(() -> rentalSummaryReader("2026-09-12").getSummary(USER_ID, SEPTEMBER, 6L, 6))
                .isInstanceOfSatisfying(
                        BusinessException.class,
                        exception -> assertThat(exception.getErrorCode()).isEqualTo(ErrorCode.PROPERTY_NOT_FOUND));
        // 형식이 틀린 ID는 저장소를 읽기 전에 400이다. 지출 목록과 같은 코드라야 화면마다 갈리지 않는다.
        for (long invalid : new long[] {0L, -1L}) {
            assertThatThrownBy(() -> rentalSummaryReader("2026-09-12").getSummary(USER_ID, SEPTEMBER, invalid, 6))
                    .isInstanceOfSatisfying(
                            BusinessException.class,
                            exception -> assertThat(exception.getErrorCode()).isEqualTo(ErrorCode.QUERY_PARAM_INVALID));
        }
        RentalSummaryResponse response = rentalSummaryReader("2026-09-12").getSummary(USER_ID, SEPTEMBER, 7L, 6);
        assertThat(response.propertyId()).isEqualTo(7L);
        assertThat(response.current().netAmount()).isZero();
        assertThat(response.comparison().changes()).isEmpty();
        verifyNoInteractions(billingPolicyRepository, paymentRepository);
    }

    /** 요약은 선택 월까지 6개월의 계약·정책·납부를 한 번씩 읽고, 지출은 같은 시작일부터 지출 종료일까지 읽는다. */
    private void givenLedger(
            YearMonth month,
            LocalDate expenseTo,
            List<Tenant> tenants,
            List<TenantBillingPolicy> policies,
            List<Payment> payments,
            List<DailyExpenseTotal> expenses) {
        givenLedger(month, expenseTo, tenants, policies, payments, expenses, 6);
    }

    private void givenLedger(
            YearMonth month,
            LocalDate expenseTo,
            List<Tenant> tenants,
            List<TenantBillingPolicy> policies,
            List<Payment> payments,
            List<DailyExpenseTotal> expenses,
            int trendMonths) {
        LocalDate from = month.minusMonths(trendMonths - 1L).atDay(1);
        LocalDate to = month.atEndOfMonth();
        given(tenantRepository.findForRentalSummary(USER_ID, null, from, to)).willReturn(tenants);
        if (!tenants.isEmpty()) {
            List<Long> tenantIds = tenants.stream().map(Tenant::getTenantId).toList();
            given(billingPolicyRepository.findAllByTenantIdInAndDeletedAtIsNull(tenantIds))
                    .willReturn(policies);
            given(paymentRepository.findAllByUserIdAndTenantIdInAndBillingMonthBetweenAndDeletedAtIsNull(
                            USER_ID, tenantIds, from, to))
                    .willReturn(payments);
        }
        given(expenseRepository.getDailyTotals(USER_ID, null, from, expenseTo)).willReturn(expenses);
    }

    private RentalSummaryReader rentalSummaryReader(String today) {
        return new RentalSummaryReader(
                tenantRepository,
                new TenantBillingDataLoader(billingPolicyRepository, paymentRepository),
                expenseRepository,
                propertyRepository,
                Clock.fixed(LocalDate.parse(today).atTime(12, 0).atZone(SEOUL).toInstant(), SEOUL));
    }

    private Tenant tenant(long tenantId, String startDate, long rentPrice, int paymentDay) {
        return TenantFixture.builder()
                .tenantId(tenantId)
                .userId(USER_ID)
                .startDate(LocalDate.parse(startDate))
                .rentPrice(rentPrice)
                .maintenanceFee(0L)
                .paymentDay(paymentDay)
                .build();
    }

    private Payment payment(long tenantId, String billingMonth, long amount, String paidAt) {
        return PaymentFixture.builder()
                .userId(USER_ID)
                .tenantId(tenantId)
                .billingMonth(YearMonth.parse(billingMonth).atDay(1))
                .paidAt(LocalDate.parse(paidAt))
                .amount(amount)
                .build();
    }

    private TenantBillingPolicy policy(
            long tenantId, long policyId, String effectiveMonth, long rentPrice, LocalDateTime deletedAt) {
        TenantBillingPolicy policy = TenantBillingPolicy.builder()
                .tenantId(tenantId)
                .effectiveFromMonth(YearMonth.parse(effectiveMonth).atDay(1))
                .rentPrice(rentPrice)
                .maintenanceFee(0L)
                .paymentDay(5)
                .build();
        // 저장된 정책은 ID가 있어 같은 시작월의 legacy 청구값보다 우선한다.
        ReflectionTestUtils.setField(policy, "tenantBillingPolicyId", policyId);
        if (deletedAt != null) {
            policy.markDeleted(deletedAt);
        }
        return policy;
    }

    private DailyExpenseTotal expense(String spentAt, ExpenseCategory category, long amount) {
        return new DailyTotalStub(LocalDate.parse(spentAt), category, amount, 1L);
    }

    private record DailyTotalStub(LocalDate spentAt, ExpenseCategory category, long amount, long count)
            implements DailyExpenseTotal {

        @Override
        public LocalDate getSpentAt() {
            return spentAt;
        }

        @Override
        public ExpenseCategory getCategory() {
            return category;
        }

        @Override
        public long getAmount() {
            return amount;
        }

        @Override
        public long getCount() {
            return count;
        }
    }
}
