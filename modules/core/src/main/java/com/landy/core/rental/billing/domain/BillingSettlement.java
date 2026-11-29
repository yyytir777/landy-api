package com.landy.core.rental.billing.domain;

import java.time.LocalDate;
import java.time.YearMonth;
import java.util.Comparator;
import java.util.List;

import com.landy.core.rental.tenant.domain.type.ChargeLine;
import com.landy.core.rental.tenant.domain.type.ChargeType;
import com.landy.core.rental.tenant.domain.type.TenantCollectionStatus;

/**
 * 한 청구 회차의 청구액·납부 반영액·잔액·납부 예정일·수납 상태다.
 *
 * <p>납부 반영액은 청구 월로 합산한 납부액을 청구액 상한으로 자른 값이다. 부분 납부는 낸 만큼 반영하고 초과 납부는
 * 그 회차의 잔액이나 수입에 더하지 않는다. 건물 요약·임차인 요약·청구 이력·미정산 계산·수익 요약이 모두 이 한 규칙으로
 * 회차를 판정한다. 합산할 납부액과 상태 판정일은 호출자가 정하므로 전월 비교와 현재 수납 현황의 결과는 다를 수 있다.
 * 청구 라인이 없는 회차는 청구액 0에 상태 PAID로 내려가며, 회차를 목록에서 뺄지는 호출자가 정한다.
 */
public record BillingSettlement(
        long rentAmount,
        long maintenanceAmount,
        long totalCharge,
        long paidAmount,
        long remainingAmount,
        LocalDate dueDate,
        TenantCollectionStatus status) {

    /** 기준일은 상태 판정에만 쓰인다. 어느 납부를 합산할지(청구 월 전체, 판정일까지 입금분 등)는 호출자가 정한다. */
    public static BillingSettlement of(
            BillingContractPeriod contract,
            BillingTerms terms,
            YearMonth billingMonth,
            long recordedAmount,
            LocalDate asOfDate) {
        LocalDate nextDueDate = BillingRule.calculateNextDueDate(contract, terms, billingMonth);
        return of(contract, terms, billingMonth, recordedAmount, asOfDate, nextDueDate);
    }

    /** 회차별 정책 이력을 반영해 다음 납부 주기가 시작되는 날부터 남은 잔액을 장기로 판정한다. */
    public static BillingSettlement of(
            BillingContractPeriod contract,
            List<EffectiveBillingTerms> policies,
            YearMonth billingMonth,
            long recordedAmount,
            LocalDate asOfDate) {
        BillingTerms terms = BillingPolicyTimeline.findEffective(policies, billingMonth)
                .orElseGet(() -> policies.stream()
                        .min(Comparator.comparing(EffectiveBillingTerms::effectiveFromMonth))
                        .orElseThrow(() -> new IllegalStateException("청구 정책이 없습니다."))
                        .terms());
        LocalDate nextDueDate = BillingRule.calculateNextDueDate(contract, terms, policies, billingMonth);
        return of(contract, terms, billingMonth, recordedAmount, asOfDate, nextDueDate);
    }

    private static BillingSettlement of(
            BillingContractPeriod contract,
            BillingTerms terms,
            YearMonth billingMonth,
            long recordedAmount,
            LocalDate asOfDate,
            LocalDate nextDueDate) {
        List<ChargeLine> chargeLines = BillingRule.billableChargeLines(contract, terms, billingMonth);
        long rentAmount = total(chargeLines, ChargeType.RENT);
        long maintenanceAmount = total(chargeLines, ChargeType.MAINTENANCE);
        long totalCharge = rentAmount + maintenanceAmount;
        long paidAmount = Math.min(Math.max(recordedAmount, 0L), totalCharge);
        long remainingAmount = totalCharge - paidAmount;
        LocalDate dueDate = BillingRule.calculateDueDate(contract, terms, billingMonth);
        return new BillingSettlement(
                rentAmount,
                maintenanceAmount,
                totalCharge,
                paidAmount,
                remainingAmount,
                dueDate,
                BillingCollectionStatusPolicy.determine(asOfDate, dueDate, nextDueDate, remainingAmount));
    }

    public boolean isBillable() {
        return totalCharge > 0L;
    }

    private static long total(List<ChargeLine> chargeLines, ChargeType type) {
        return chargeLines.stream()
                .filter(line -> line.chargeType() == type)
                .mapToLong(ChargeLine::amount)
                .sum();
    }
}
