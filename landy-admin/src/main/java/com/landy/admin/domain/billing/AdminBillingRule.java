package com.landy.admin.domain.billing;

import java.time.LocalDate;
import java.time.YearMonth;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;

import com.landy.admin.domain.type.AdminRentChargeFrequency;

/**
 * 귀속월의 청구 라인과 납부 예정일을 계산한다.
 *
 * <p>관리자가 적재한 초기 납부를 사용자 경로가 같은 회차·금액으로 다시 계산하므로 규칙은 사용자 경로와 같아야 한다. 로직은 공유하지
 * 않고, 같은 입력에서 같은 결과를 내는지는 core 데이터 계약 테스트의 시나리오 대조가 지킨다.
 */
public final class AdminBillingRule {

    private AdminBillingRule() {}

    /** 이 귀속월에 청구가 발생하는 라인만 파생한다. 관리비는 0원이면 라인을 만들지 않는다. */
    public static List<AdminChargeLine> billableChargeLines(
            AdminBillingContractPeriod contract, AdminBillingTerms terms, YearMonth billingMonth) {
        List<AdminChargeLine> chargeLines = new ArrayList<>();
        if (isRentBillable(contract, terms, billingMonth)) {
            chargeLines.add(new AdminChargeLine(AdminChargeType.RENT, terms.rentPrice()));
        }
        if (terms.maintenanceFee() > 0L && isMaintenanceBillable(contract, terms, billingMonth)) {
            chargeLines.add(new AdminChargeLine(AdminChargeType.MAINTENANCE, terms.maintenanceFee()));
        }
        return List.copyOf(chargeLines);
    }

    /** 계약 안에서 청구 회차가 발생하는지 판정할 귀속월 안의 기준일이다. */
    public static LocalDate calculateBillingReferenceDate(AdminBillingTerms terms, YearMonth billingMonth) {
        return terms.billingTiming().calculateBillingReferenceDate(billingMonth, terms.paymentDay());
    }

    /**
     * 청구 시점을 반영한 납부 예정일이다. 일시납의 첫 회차는 귀속월 납부일이 계약 시작일보다 이를 수 있으므로 계약 시작일로
     * 끌어올려 계약 전에 납부 예정이 되지 않게 한다.
     */
    public static LocalDate calculateDueDate(
            AdminBillingContractPeriod contract, AdminBillingTerms terms, YearMonth billingMonth) {
        LocalDate dueDate =
                terms.billingTiming().calculateDueDate(billingMonth, terms.paymentDay(), terms.rentChargeFrequency());
        if (terms.rentChargeFrequency() == AdminRentChargeFrequency.MONTHLY
                || !dueDate.isBefore(contract.startDate())) {
            return dueDate;
        }
        return contract.startDate();
    }

    /** 월세는 귀속월 기준일이 계약 안일 때, 일시납은 계약 시작월에만 청구한다. */
    private static boolean isRentBillable(
            AdminBillingContractPeriod contract, AdminBillingTerms terms, YearMonth billingMonth) {
        if (terms.rentChargeFrequency() == AdminRentChargeFrequency.MONTHLY) {
            LocalDate billingReferenceDate = calculateBillingReferenceDate(terms, billingMonth);
            return contract.contains(billingReferenceDate);
        }
        if (!terms.rentChargeFrequency().isPeriodStart(contract.anchorMonth(), billingMonth)) {
            return false;
        }
        return isContractPeriodBillable(contract, billingMonth);
    }

    /** 월세 계약의 관리비는 임대료와 같은 기준일로, 일시납 계약의 관리비는 매월 계약 시작일 기준 회차로 청구한다. */
    private static boolean isMaintenanceBillable(
            AdminBillingContractPeriod contract, AdminBillingTerms terms, YearMonth billingMonth) {
        if (terms.rentChargeFrequency() == AdminRentChargeFrequency.MONTHLY) {
            LocalDate billingReferenceDate = calculateBillingReferenceDate(terms, billingMonth);
            return contract.contains(billingReferenceDate);
        }
        return isContractPeriodBillable(contract, billingMonth);
    }

    /** 일시납 계약은 납부일과 별개로 계약 시작일을 기준으로 매월 관리비 회차를 만든다. */
    public static boolean isContractPeriodBillable(AdminBillingContractPeriod contract, YearMonth billingMonth) {
        long monthsFromAnchor = ChronoUnit.MONTHS.between(contract.anchorMonth(), billingMonth);
        if (monthsFromAnchor < 0L) {
            return false;
        }
        LocalDate periodStartDate = contract.startDate().plusMonths(monthsFromAnchor);
        if (periodStartDate.getDayOfMonth() < contract.startDate().getDayOfMonth()) {
            periodStartDate = periodStartDate.plusDays(1);
        }
        return contract.contains(periodStartDate);
    }
}
