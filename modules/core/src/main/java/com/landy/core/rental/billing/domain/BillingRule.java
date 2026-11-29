package com.landy.core.rental.billing.domain;

import java.time.LocalDate;
import java.time.YearMonth;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;

import com.landy.core.rental.tenant.domain.type.BillingCycle;
import com.landy.core.rental.tenant.domain.type.ChargeLine;
import com.landy.core.rental.tenant.domain.type.ChargeType;

/** 임대 대상의 저장 방식과 무관하게 청구 라인과 납부 예정일을 계산한다. */
public final class BillingRule {

    private BillingRule() {}

    public static List<ChargeLine> billableChargeLines(
            BillingContractPeriod contract, BillingTerms terms, YearMonth billingMonth) {
        List<ChargeLine> chargeLines = new ArrayList<>();
        if (isRentBillable(contract, terms, billingMonth)) {
            chargeLines.add(new ChargeLine(ChargeType.RENT, terms.rentPrice()));
        }
        if (terms.maintenanceFee() > 0L && isMaintenanceBillable(contract, terms, billingMonth)) {
            chargeLines.add(new ChargeLine(ChargeType.MAINTENANCE, terms.maintenanceFee()));
        }
        return List.copyOf(chargeLines);
    }

    public static LocalDate calculateBillingReferenceDate(BillingTerms terms, YearMonth billingMonth) {
        return terms.billingTiming().calculateBillingReferenceDate(billingMonth, terms.paymentDay());
    }

    public static LocalDate calculateDueDate(
            BillingContractPeriod contract, BillingTerms terms, YearMonth billingMonth) {
        LocalDate dueDate =
                terms.billingTiming().calculateDueDate(billingMonth, terms.paymentDay(), terms.rentBillingCycle());
        if (terms.rentBillingCycle() == BillingCycle.MONTHLY || !dueDate.isBefore(contract.startDate())) {
            return dueDate;
        }
        return contract.startDate();
    }

    /** 다음 청구 주기의 납부일을 구한다. 종료 후에도 남은 잔액은 마지막 조건의 다음 주기부터 장기로 표시한다. */
    public static LocalDate calculateNextDueDate(
            BillingContractPeriod contract, BillingTerms terms, YearMonth billingMonth) {
        return calculateNextDueDate(contract, terms, List.of(), billingMonth);
    }

    /**
     * 다음 귀속월의 정책과 원래 납부일을 적용해 월말 보정이 누적되지 않게 한다.
     * 일시납도 종전 연세의 장기 미납 경과 기준을 유지한다. 실제 다음 임대료를 만들지는 않는다.
     * 종료일은 상태 판정에만 제외하며 새 청구를 만들지는 않는다.
     */
    public static LocalDate calculateNextDueDate(
            BillingContractPeriod contract,
            BillingTerms currentTerms,
            List<EffectiveBillingTerms> policies,
            YearMonth billingMonth) {
        BillingContractPeriod recurringContract = new BillingContractPeriod(contract.startDate(), null);
        List<EffectiveBillingTerms> applicablePolicies = policies.stream()
                .filter(policy -> contract.endDate() == null
                        || !policy.effectiveFromMonth().isAfter(contract.endDate()))
                .toList();
        YearMonth lastPolicyMonth = applicablePolicies.stream()
                .map(policy -> YearMonth.from(policy.effectiveFromMonth()))
                .max(YearMonth::compareTo)
                .orElse(billingMonth);
        YearMonth lastCandidate =
                lastPolicyMonth.isAfter(billingMonth) ? lastPolicyMonth.plusMonths(12) : billingMonth.plusMonths(12);
        for (YearMonth candidate = billingMonth.plusMonths(1);
                !candidate.isAfter(lastCandidate);
                candidate = candidate.plusMonths(1)) {
            BillingTerms nextTerms = BillingPolicyTimeline.findEffective(applicablePolicies, candidate)
                    .orElse(currentTerms);
            long nextCharge = nextTerms.rentBillingCycle() == BillingCycle.ONE_TIME
                    ? nextTerms.maintenanceFee()
                            + (ChronoUnit.MONTHS.between(contract.anchorMonth(), candidate) % 12 == 0
                                    ? nextTerms.rentPrice()
                                    : 0L)
                    : billableChargeLines(recurringContract, nextTerms, candidate).stream()
                            .mapToLong(ChargeLine::amount)
                            .sum();
            if (nextCharge > 0L) {
                return calculateDueDate(recurringContract, nextTerms, candidate);
            }
        }
        // 이후 정책이 0원이어도 이미 남은 채무의 장기 전환은 그 회차의 원래 납부 주기를 따른다.
        int months = currentTerms.rentBillingCycle() == BillingCycle.ONE_TIME && currentTerms.maintenanceFee() == 0L
                ? 12
                : 1;
        return calculateDueDate(recurringContract, currentTerms, billingMonth.plusMonths(months));
    }

    private static boolean isRentBillable(BillingContractPeriod contract, BillingTerms terms, YearMonth billingMonth) {
        if (terms.rentBillingCycle() == BillingCycle.MONTHLY) {
            LocalDate billingReferenceDate = calculateBillingReferenceDate(terms, billingMonth);
            return contract.contains(billingReferenceDate);
        }
        if (!terms.rentBillingCycle().isPeriodStart(contract.anchorMonth(), billingMonth)) {
            return false;
        }
        return isContractPeriodBillable(contract, billingMonth);
    }

    private static boolean isMaintenanceBillable(
            BillingContractPeriod contract, BillingTerms terms, YearMonth billingMonth) {
        if (terms.rentBillingCycle() == BillingCycle.MONTHLY) {
            LocalDate billingReferenceDate = calculateBillingReferenceDate(terms, billingMonth);
            return contract.contains(billingReferenceDate);
        }
        return isContractPeriodBillable(contract, billingMonth);
    }

    /** 기간 일시납은 납부일과 별개로 계약 시작일을 기준으로 월 관리비 회차를 만든다. */
    public static boolean isContractPeriodBillable(BillingContractPeriod contract, YearMonth billingMonth) {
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
