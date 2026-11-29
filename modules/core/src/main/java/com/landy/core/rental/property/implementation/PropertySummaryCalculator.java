package com.landy.core.rental.property.implementation;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.YearMonth;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;

import org.springframework.stereotype.Component;

import lombok.RequiredArgsConstructor;

import com.landy.core.rental.billing.domain.BillingSettlement;
import com.landy.core.rental.property.application.dto.PropertySummaryCalculation;
import com.landy.core.rental.tenant.domain.entity.Tenant;
import com.landy.core.rental.tenant.domain.entity.TenantBillingPolicy;
import com.landy.core.rental.tenant.domain.type.TenantCollectionStatus;
import com.landy.core.rental.tenant.implementation.OldestOutstandingBillingCalculator;
import com.landy.core.rental.tenant.implementation.OldestOutstandingBillingCalculator.BillingData;
import com.landy.core.rental.tenant.implementation.OldestOutstandingBillingCalculator.Calculation;
import com.landy.core.rental.tenant.implementation.OldestOutstandingBillingCalculator.OutstandingBilling;

/** 일괄 조회된 청구 원천으로 건물 요약과 연락처의 동일한 수납 상태를 계산한다. DB 조회는 수행하지 않는다. */
@Component
@RequiredArgsConstructor
public class PropertySummaryCalculator {

    private final OldestOutstandingBillingCalculator oldestOutstandingBillingCalculator;

    /** 선택 월과 계약 기간이 겹치거나 실제 청구·이전 미납이 있는 임차인을 표시한다. */
    public PropertySummaryCalculation calculate(
            Long propertyId,
            List<Tenant> tenants,
            YearMonth billingMonth,
            LocalDateTime calculatedAt,
            Map<Long, BillingData> billingDataByTenant) {
        LocalDate today = calculatedAt.toLocalDate();
        LocalDate contractReferenceDate = getContractReferenceDate(billingMonth, YearMonth.from(today), today);
        List<TenantCalculation> tenantCalculations =
                calculateTenantAmounts(tenants, billingMonth, today, contractReferenceDate, billingDataByTenant);
        CollectionAmounts amounts = tenantCalculations.stream()
                .map(TenantCalculation::amounts)
                .reduce(CollectionAmounts.empty(), CollectionAmounts::plus);
        List<PropertySummaryCalculation.TenantSummary> tenantSummaries = tenantCalculations.stream()
                .filter(calculation -> calculation.selectedMonthVisible()
                        || calculation.amounts().outstandingAmount() > 0L)
                .map(this::toCalculatedTenantSummary)
                .toList();

        String billingMonthValue = billingMonth.toString();
        PropertySummaryCalculation.Amounts calculatedAmounts = PropertySummaryCalculation.Amounts.of(
                amounts.depositTotalAmount(),
                amounts.totalAmount(),
                amounts.paidAmount(),
                amounts.unpaidAmount(),
                amounts.scheduledAmount(),
                amounts.overdueAmount());
        return new PropertySummaryCalculation(
                propertyId, billingMonthValue, calculatedAt, calculatedAmounts, tenantSummaries);
    }

    /** 미리 읽은 청구·납부 데이터를 각 임차인의 선택 귀속월 정책과 결합해 집계용 계산 결과를 만든다. */
    private List<TenantCalculation> calculateTenantAmounts(
            List<Tenant> tenants,
            YearMonth billingMonth,
            LocalDate today,
            LocalDate contractReferenceDate,
            Map<Long, BillingData> billingDataByTenant) {
        return tenants.stream()
                .map(tenant -> {
                    BillingData billingData =
                            billingDataByTenant.getOrDefault(tenant.getTenantId(), BillingData.empty());
                    TenantBillingPolicy billingPolicy =
                            oldestOutstandingBillingCalculator.resolveBillingPolicy(tenant, billingMonth, billingData);
                    return new TenantCalculation(
                            tenant,
                            billingPolicy,
                            billingMonth,
                            today,
                            isVisibleInMonth(tenant, billingPolicy, billingMonth),
                            calculateTenantAmounts(tenant, billingMonth, today, contractReferenceDate, billingData));
                })
                .toList();
    }

    /** 청구액·잔액·납부일로 임차인별 표시 상태와 연체 일수를 결정한다. 계약 조건 금액과 실제 선택월 청구액을 구분해 연세 계약도 정확히 표시한다. */
    private PropertySummaryCalculation.TenantSummary toCalculatedTenantSummary(TenantCalculation calculation) {
        Tenant tenant = calculation.tenant();
        TenantBillingPolicy billingPolicy = calculation.billingPolicy();
        CollectionAmounts amounts = calculation.amounts();
        // 상태와 월 청구액은 선택 귀속월의 청구 라인 합계로 맞춘다. 임대료·관리비 개별 필드는
        // 계약 조건이므로, 연세의 임대료가 없는 달에는 두 필드의 합과 월 청구액이 다를 수 있다.
        long selectedMonthCharge = billingPolicy.getTotalChargeFor(tenant, calculation.billingMonth());
        TenantCollectionStatus status = determineTenantStatus(selectedMonthCharge, amounts);
        LocalDate paymentDueDate =
                selectedMonthCharge == 0L ? null : billingPolicy.calculateDueDate(tenant, calculation.billingMonth());
        return new PropertySummaryCalculation.TenantSummary(
                tenant.getTenantId(),
                tenant.getPropertyId(),
                tenant.getRoomId(),
                tenant.getName(),
                status,
                amounts.overdueAmount(),
                amounts.outstandingAmount(),
                billingPolicy.getPaymentDay(),
                billingPolicy.getBillingTiming(),
                billingPolicy.getRentBillingCycle(),
                paymentDueDate,
                calculateOverdueDays(status, amounts.oldestOutstandingDueDate(), calculation.today()),
                billingPolicy.getRentPrice(),
                billingPolicy.getMaintenanceFee(),
                selectedMonthCharge,
                tenant.getContractType(),
                tenant.getParkingEnabled(),
                tenant.getVehicleNumber());
    }

    // 경과일의 종료일은 선택 월과 무관하게 언제나 오늘이다.
    // 선택 월 말일을 쓰면 미납 판정(현재 시점 기준)과 시점이 어긋나, 같은 미납 건인데도
    // 6월로 보면 74일, 7월로 보면 105일처럼 조회한 월에 따라 연체 일수가 달라진다.
    /** 미납·장기 연체 모두 가장 오래된 미정산 예정일부터 경과일을 계산한다. 해당 상태가 아니면 일수를 표시하지 않는다. */
    private Integer calculateOverdueDays(
            TenantCollectionStatus status, LocalDate oldestOutstandingDueDate, LocalDate today) {
        if (status != TenantCollectionStatus.OVERDUE && status != TenantCollectionStatus.UNPAID) {
            return null;
        }

        if (oldestOutstandingDueDate == null) {
            return null;
        }

        long elapsedDays = Math.max(ChronoUnit.DAYS.between(oldestOutstandingDueDate, today), 0L);
        return Math.toIntExact(elapsedDays);
    }

    /** 장기 연체·일반 미납을 선택월 완납보다 우선하여 이전 단일 미납도 놓치지 않는다. */
    private TenantCollectionStatus determineTenantStatus(long selectedMonthCharge, CollectionAmounts amounts) {
        if (amounts.overdueAmount() > 0L) {
            return TenantCollectionStatus.OVERDUE;
        }
        if (amounts.unpaidAmount() > 0L) {
            return TenantCollectionStatus.UNPAID;
        }
        if (amounts.paidAmount() >= selectedMonthCharge) {
            return TenantCollectionStatus.PAID;
        }
        return TenantCollectionStatus.SCHEDULED;
    }

    /** 선택월 청구와 이전 미납을 합치며 다음 납부 주기가 지난 회차가 있으면 도래한 잔액 전부를 장기 연체로 묶는다. */
    private CollectionAmounts calculateTenantAmounts(
            Tenant tenant,
            YearMonth billingMonth,
            LocalDate today,
            LocalDate contractReferenceDate,
            BillingData billingData) {
        YearMonth currentMonth = YearMonth.from(today);
        YearMonth lastCarriedMonth = (billingMonth.isBefore(currentMonth) ? billingMonth : currentMonth).minusMonths(1);
        Calculation carried =
                oldestOutstandingBillingCalculator.calculateThrough(tenant, today, lastCarriedMonth, billingData);
        BillingSettlement settlement = oldestOutstandingBillingCalculator.settle(
                tenant, billingMonth, billingData.paidAmounts().getOrDefault(billingMonth, 0L), today, billingData);
        boolean hasOverdue = settlement.status() == TenantCollectionStatus.OVERDUE
                || carried.outstandingBillings().stream()
                        .anyMatch(billing -> billing.status() == TenantCollectionStatus.OVERDUE);
        if (hasOverdue) {
            // 후불의 직전 귀속월처럼 당일 도래한 이전 회차도 장기 연체와 함께 수납할 수 있다.
            Calculation collectible =
                    oldestOutstandingBillingCalculator.calculateCollectible(tenant, today, billingData);
            carried = new Calculation(collectible.outstandingBillings().stream()
                    .filter(billing -> !billing.billingMonth().isAfter(lastCarriedMonth))
                    .toList());
        }
        long outstandingAmount = carried.totalOutstandingAmount();
        LocalDate oldestOutstandingDueDate = carried.outstandingBillings().stream()
                .map(OutstandingBilling::dueDate)
                .min(LocalDate::compareTo)
                .orElse(null);
        // 보증금만 today가 아닌 contractReferenceDate로 판정한다. 금액 집계는 현재 시점 기준이지만
        // 보증금 총액은 "선택 월에 보관 중이던 금액"이라, 과거 월에는 그 달에 계약 중이던 임차인만 세야 한다.
        long depositAmount = tenant.isInContract(contractReferenceDate) ? tenant.getDepositAmount() : 0L;

        long remainingAmount = settlement.remainingAmount();
        long scheduledAmount = 0L;
        switch (settlement.status()) {
            case SCHEDULED -> {
                if (hasOverdue && settlement.dueDate().equals(today)) {
                    outstandingAmount += remainingAmount;
                    oldestOutstandingDueDate =
                            CollectionAmounts.earlierOf(oldestOutstandingDueDate, settlement.dueDate());
                } else {
                    scheduledAmount = remainingAmount;
                }
            }
            case OVERDUE, UNPAID -> {
                outstandingAmount += remainingAmount;
                oldestOutstandingDueDate = CollectionAmounts.earlierOf(oldestOutstandingDueDate, settlement.dueDate());
            }
            case PAID -> {}
        }

        return CollectionAmounts.of(
                depositAmount,
                settlement.paidAmount(),
                hasOverdue ? 0L : outstandingAmount,
                scheduledAmount,
                hasOverdue ? outstandingAmount : 0L,
                oldestOutstandingDueDate);
    }

    /** 청구 여부와 별개로 선택 월에 계약 기간이 남아 있으면 표시 대상으로 삼는다. */
    private boolean isVisibleInMonth(Tenant tenant, TenantBillingPolicy billingPolicy, YearMonth billingMonth) {
        return tenant.overlapsContractMonth(billingMonth)
                || !billingPolicy.billableChargeLines(tenant, billingMonth).isEmpty();
    }

    // 보증금 총액은 "선택 월에 보관 중이던 금액"이므로 과거 월은 그 달 말일을 계약 판정 기준으로 삼는다
    /** 과거월은 월말, 당월·미래월은 오늘로 계약 보유 시점을 정해 보증금 집계 기준을 일관되게 유지한다. */
    private LocalDate getContractReferenceDate(YearMonth billingMonth, YearMonth currentMonth, LocalDate today) {
        return billingMonth.isBefore(currentMonth) ? billingMonth.atEndOfMonth() : today;
    }

    // today는 경과일과 현재 월 판정용 조회 시점이며, 과거 월의 계약 판정 기준일과 분리한다.
    private record TenantCalculation(
            Tenant tenant,
            TenantBillingPolicy billingPolicy,
            YearMonth billingMonth,
            LocalDate today,
            boolean selectedMonthVisible,
            CollectionAmounts amounts) {}

    private record CollectionAmounts(
            long depositTotalAmount,
            long totalAmount,
            long paidAmount,
            long unpaidAmount,
            long scheduledAmount,
            long overdueAmount,
            LocalDate oldestOutstandingDueDate) {

        private long outstandingAmount() {
            return unpaidAmount + overdueAmount;
        }

        /** 임차인이 없는 건물도 금액 합계를 0으로 표현할 수 있도록 집계의 초기값을 만든다. */
        private static CollectionAmounts empty() {
            return new CollectionAmounts(0L, 0L, 0L, 0L, 0L, 0L, null);
        }

        /** 납부·미납·예정·연체 금액에서 전체 수납 대상 금액을 계산해 세부 합계와 총액을 일치시킨다. */
        private static CollectionAmounts of(
                long depositTotalAmount,
                long paidAmount,
                long unpaidAmount,
                long scheduledAmount,
                long overdueAmount,
                LocalDate oldestOutstandingDueDate) {
            long totalAmount = paidAmount + unpaidAmount + scheduledAmount + overdueAmount;
            return new CollectionAmounts(
                    depositTotalAmount,
                    totalAmount,
                    paidAmount,
                    unpaidAmount,
                    scheduledAmount,
                    overdueAmount,
                    oldestOutstandingDueDate);
        }

        /** 임차인별 금액을 건물 합계에 누적하고 가장 오래된 미납 예정일을 유지한다. */
        private CollectionAmounts plus(CollectionAmounts other) {
            return new CollectionAmounts(
                    depositTotalAmount + other.depositTotalAmount,
                    totalAmount + other.totalAmount,
                    paidAmount + other.paidAmount,
                    unpaidAmount + other.unpaidAmount,
                    scheduledAmount + other.scheduledAmount,
                    overdueAmount + other.overdueAmount,
                    earlierOf(oldestOutstandingDueDate, other.oldestOutstandingDueDate));
        }

        /** 미납이 없는 쪽의 null은 건너뛰고 더 이른 예정일을 선택해 건물의 대표 연체 기준일을 찾는다. */
        private static LocalDate earlierOf(LocalDate first, LocalDate second) {
            if (first == null) {
                return second;
            }
            if (second == null) {
                return first;
            }
            return first.isBefore(second) ? first : second;
        }
    }
}
