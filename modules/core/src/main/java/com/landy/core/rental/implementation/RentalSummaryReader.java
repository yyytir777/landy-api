package com.landy.core.rental.implementation;

import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.stream.IntStream;

import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import lombok.RequiredArgsConstructor;

import com.landy.core.rental.billing.domain.BillingPolicyTimeline;
import com.landy.core.rental.billing.domain.BillingSettlement;
import com.landy.core.rental.billing.domain.BillingTerms;
import com.landy.core.rental.expense.application.readmodel.DailyExpenseTotal;
import com.landy.core.rental.expense.implementation.ExpenseEntryReader;
import com.landy.core.rental.expense.implementation.ExpenseResponseMapper;
import com.landy.core.rental.property.domain.entity.Property;
import com.landy.core.rental.property.infra.persistence.PropertyRepository;
import com.landy.core.rental.tenant.application.readmodel.TenantBillingHistoryData;
import com.landy.core.rental.tenant.domain.entity.Tenant;
import com.landy.core.rental.tenant.implementation.TenantBillingDataLoader;
import com.landy.core.rental.tenant.infra.persistence.TenantRepository;
import com.landy.usecases.global.exception.BusinessException;
import com.landy.usecases.global.exception.ErrorCode;
import com.landy.usecases.rental.application.dto.RentalSummaryResponse;
import com.landy.usecases.rental.application.dto.RentalSummaryResponse.Change;
import com.landy.usecases.rental.application.dto.RentalSummaryResponse.ChangeType;
import com.landy.usecases.rental.application.dto.RentalSummaryResponse.Comparison;
import com.landy.usecases.rental.application.dto.RentalSummaryResponse.ComparisonType;
import com.landy.usecases.rental.application.dto.RentalSummaryResponse.IncomeSummary;
import com.landy.usecases.rental.application.dto.RentalSummaryResponse.PeriodSummary;
import com.landy.usecases.rental.application.dto.RentalSummaryResponse.TrendPoint;
import com.landy.usecases.rental.expense.application.dto.ExpenseSummary;
import com.landy.usecases.rental.expense.application.dto.ExpenseSummary.CategoryTotal;
import com.landy.usecases.rental.payment.application.dto.PaymentResponse;

/**
 * 귀속월별 납부 상태와 대표 납부일로 임대 수익을 집계한다.
 *
 * <p>회차 판정은 건물 요약·청구 이력과 같은 {@link BillingSettlement} 규칙이다. 부분 납부는 낸 만큼, 초과 납부는
 * 청구액까지만 수입에 반영하고, 납부 예정일이 지나지 않은 SCHEDULED 회차는 완료·미납 건수에서 제외한다.
 * 잔액은 해당 귀속월의 회차 상태별로 합산하며, 이전 귀속월의 연체는 이월하지 않는다.
 * 거래 이력이나 별도 수입 원장을 만들지 않으며 INITIALIZED도 기존 납부 상태로 취급한다.
 */
@Component
@Transactional(readOnly = true)
@RequiredArgsConstructor
public class RentalSummaryReader {

    private final TenantRepository tenantRepository;
    private final TenantBillingDataLoader tenantBillingDataLoader;
    private final ExpenseEntryReader expenseEntryReader;
    private final PropertyRepository propertyRepository;
    private final Clock clock;

    /**
     * 요청한 추이 기간에 필요한 계약·정책·납부·지출을 일괄 조회한다. 현재 월은 전월 동일 일자까지 비교하고,
     * 과거 월끼리는 오늘까지 갱신된 납부 상태와 각 월 전체 지출을 비교한다.
     */
    public RentalSummaryResponse getSummary(Long userId, YearMonth month, Long propertyId, int trendMonths) {
        if (trendMonths != 6 && trendMonths != 12 && trendMonths != 24) {
            throw BusinessException.of(ErrorCode.QUERY_PARAM_INVALID);
        }
        LocalDateTime calculatedAt = LocalDateTime.now(clock);
        LocalDate today = calculatedAt.toLocalDate();
        YearMonth currentMonth = YearMonth.from(today);
        if (month.isAfter(currentMonth)) {
            throw BusinessException.of(ErrorCode.RENTAL_MONTH_INVALID);
        }
        boolean isCurrentMonth = month.equals(currentMonth);
        LocalDate to = isCurrentMonth ? today : month.atEndOfMonth();
        if (propertyId != null) {
            validatePropertyOwner(userId, propertyId);
        }
        List<YearMonth> months = IntStream.range(0, trendMonths)
                .mapToObj(offset -> month.minusMonths(trendMonths - 1L - offset))
                .toList();
        LocalDate from = months.getFirst().atDay(1);
        IncomeData incomeData = loadIncome(userId, propertyId, from, month.atEndOfMonth());
        List<DailyExpenseTotal> expenseData = expenseEntryReader.getDailyTotals(userId, propertyId, from, to);
        PeriodSummary current = summarize(month, to, today, incomeData, expenseData);
        YearMonth previousMonth = month.minusMonths(1);
        LocalDate previousTo = isCurrentMonth
                ? previousMonth.atDay(Math.min(today.getDayOfMonth(), previousMonth.lengthOfMonth()))
                : previousMonth.atEndOfMonth();
        // 이번 달의 비교는 전월 같은 날의 납부 상태, 과거 월끼리는 현재 저장된 납부 상태로 계산한다.
        LocalDate previousPaymentAsOfDate = isCurrentMonth ? previousTo : today;
        Comparison comparison = compare(
                current,
                summarize(previousMonth, previousTo, previousPaymentAsOfDate, incomeData, expenseData),
                isCurrentMonth);
        List<TrendPoint> trend = months.stream()
                .map(trendMonth -> {
                    PeriodSummary point = trendMonth.equals(month)
                            ? current
                            : summarize(trendMonth, trendMonth.atEndOfMonth(), today, incomeData, expenseData);
                    return new TrendPoint(
                            trendMonth, point.income().amount(), point.expense().amount(), point.netAmount());
                })
                .toList();
        return new RentalSummaryResponse(month, propertyId, calculatedAt, current, comparison, trend);
    }

    /** 건물 필터의 형식과 소유권을 확인하되 과거 수익을 볼 수 있도록 삭제된 본인 건물도 허용한다. */
    private void validatePropertyOwner(Long userId, Long propertyId) {
        // 형식이 틀린 ID는 조회 전에 400이다. 지출 목록과 같은 규칙이라야 같은 필터가 화면마다 다른 코드를 내지 않는다.
        if (propertyId <= 0) {
            throw BusinessException.of(ErrorCode.QUERY_PARAM_INVALID);
        }
        Property property = propertyRepository
                .findById(propertyId)
                .orElseThrow(() -> BusinessException.of(ErrorCode.PROPERTY_NOT_FOUND));
        if (!Objects.equals(property.getUserId(), userId)) {
            throw BusinessException.of(ErrorCode.PROPERTY_FORBIDDEN);
        }
    }

    /** 집계 기간과 겹치는 계약을 찾고 청구 정책·납부 이력을 묶어 읽어 월별 계산의 공통 입력으로 만든다. */
    private IncomeData loadIncome(Long userId, Long propertyId, LocalDate from, LocalDate to) {
        List<Tenant> tenants = tenantRepository.findForRentalSummary(userId, propertyId, from, to);
        Map<Long, TenantBillingHistoryData> billingHistories =
                tenantBillingDataLoader.loadHistories(userId, tenants, from, to);
        return new IncomeData(tenants, billingHistories);
    }

    /** 귀속월의 청구 규칙과 대표 납부일 기준으로 수입·미납을 계산하고 지정 종료일까지의 지출을 차감한다. 삭제 계약은 보존 납부가 있는 회차만 반영한다. */
    private PeriodSummary summarize(
            YearMonth month,
            LocalDate expenseTo,
            LocalDate paymentAsOfDate,
            IncomeData incomeData,
            List<DailyExpenseTotal> expenses) {
        long incomeAmount = 0L;
        long paidCount = 0L;
        long unpaidCount = 0L;
        long scheduledAmount = 0L;
        long unpaidAmount = 0L;
        long overdueAmount = 0L;
        for (Tenant tenant : incomeData.tenants()) {
            TenantBillingHistoryData history = incomeData.histories().get(tenant.getTenantId());
            PaymentResponse payment = history.payments().get(month);
            // 삭제된 계약은 보존 납부가 있는 회차만 복원하며, 새 미납 회차를 만들지 않는다.
            if (tenant.isDeleted() && payment == null) {
                continue;
            }
            Optional<BillingTerms> terms =
                    BillingPolicyTimeline.findEffective(history.account().policies(), month);
            if (terms.isEmpty()) {
                continue;
            }
            // 대표 납부일이 판정일 이후이면 누적 납부액 전체를 제외한다. 그 이전의 부분 납부액은 복원하지 않는다.
            // 선납을 포함하도록 날짜 하한은 두지 않는다.
            long recordedAmount = payment == null || payment.paidAt().isAfter(paymentAsOfDate) ? 0L : payment.amount();
            BillingSettlement settlement = BillingSettlement.of(
                    history.account().contract(), history.account().policies(), month, recordedAmount, paymentAsOfDate);
            if (!settlement.isBillable()) {
                continue;
            }
            incomeAmount = Math.addExact(incomeAmount, settlement.paidAmount());
            switch (settlement.status()) {
                case PAID -> paidCount++;
                case SCHEDULED -> scheduledAmount = Math.addExact(scheduledAmount, settlement.remainingAmount());
                case UNPAID -> {
                    unpaidCount++;
                    unpaidAmount = Math.addExact(unpaidAmount, settlement.remainingAmount());
                }
                case OVERDUE -> {
                    unpaidCount++;
                    overdueAmount = Math.addExact(overdueAmount, settlement.remainingAmount());
                }
            }
        }
        ExpenseSummary expense = ExpenseResponseMapper.toExpenseSummary(expenses, month.atDay(1), expenseTo);
        return new PeriodSummary(
                month,
                month.atDay(1),
                expenseTo,
                paymentAsOfDate,
                new IncomeSummary(incomeAmount, paidCount, unpaidCount, scheduledAmount, unpaidAmount, overdueAmount),
                expense,
                Math.subtractExact(incomeAmount, expense.amount()));
    }

    /** 전월 대비 순수익 변화를 수입과 지출 카테고리의 영향으로 나누고 절대 영향이 큰 순서로 정렬한다. */
    private Comparison compare(PeriodSummary current, PeriodSummary previous, boolean isCurrentMonth) {
        long incomeImpact =
                Math.subtractExact(current.income().amount(), previous.income().amount());
        long expenseImpact = Math.subtractExact(
                previous.expense().amount(), current.expense().amount());
        List<Change> changes = new ArrayList<>();
        if (incomeImpact != 0L) {
            changes.add(new Change(
                    ChangeType.INCOME,
                    null,
                    previous.income().amount(),
                    current.income().amount(),
                    incomeImpact));
        }
        for (CategoryTotal category : current.expense().categories()) {
            long before = previous.expense().amountOf(category.category());
            long impact = Math.subtractExact(before, category.amount());
            if (impact != 0L) {
                changes.add(new Change(ChangeType.EXPENSE, category.category(), before, category.amount(), impact));
            }
        }
        changes.sort(Comparator.comparingLong((Change change) -> Math.abs(change.impactAmount()))
                .reversed());
        return new Comparison(
                isCurrentMonth ? ComparisonType.SAME_PERIOD : ComparisonType.PREVIOUS_MONTH,
                previous,
                incomeImpact,
                expenseImpact,
                Math.subtractExact(current.netAmount(), previous.netAmount()),
                List.copyOf(changes));
    }

    private record IncomeData(List<Tenant> tenants, Map<Long, TenantBillingHistoryData> histories) {}
}
