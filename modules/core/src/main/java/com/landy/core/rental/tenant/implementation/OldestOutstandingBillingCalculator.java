package com.landy.core.rental.tenant.implementation;

import java.time.LocalDate;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

import org.springframework.stereotype.Component;

import com.landy.core.rental.billing.domain.BillingSettlement;
import com.landy.core.rental.billing.domain.EffectiveBillingTerms;
import com.landy.core.rental.payment.application.calculation.OutstandingCalculation;
import com.landy.core.rental.payment.application.calculation.PaymentAccountSnapshot;
import com.landy.core.rental.payment.application.calculation.PaymentRuleEngine;
import com.landy.core.rental.payment.application.calculation.RecordedPaymentSnapshot;
import com.landy.core.rental.tenant.domain.entity.Tenant;
import com.landy.core.rental.tenant.domain.entity.TenantBillingPolicy;
import com.landy.core.rental.tenant.domain.type.TenantCollectionStatus;

/**
 * 미리 조회한 청구 정책과 납부 합계를 사용해 임차인의 미정산 청구 월을 계산한다.
 *
 * <p>저장소를 직접 조회하지 않아 사용자 단위 배치와 건물 요약이 같은 판정 규칙을 사용하면서도 N+1 조회를 만들지 않는다.
 * 청구 기준일이 계약 기간 안에 있고 납부 예정일이 기준일보다 이전인 청구 월만 미정산 대상으로 본다.
 */
@Component
public class OldestOutstandingBillingCalculator {

    private final PaymentRuleEngine paymentRuleEngine;

    public OldestOutstandingBillingCalculator(PaymentRuleEngine paymentRuleEngine) {
        this.paymentRuleEngine = paymentRuleEngine;
    }

    /** 계약 시작 월부터 기준일이 속한 월까지 훑어 가장 오래된 미정산 청구 월과 전체 잔액을 계산한다. */
    public Calculation calculate(Tenant tenant, LocalDate asOfDate, BillingData billingData) {
        return calculateThrough(tenant, asOfDate, YearMonth.from(asOfDate), billingData);
    }

    /**
     * 건물의 과거·미래 월 요약처럼 탐색 상한 월이 따로 필요한 경우에 사용한다.
     * 기준일보다 이전이라는 판정은 유지하므로 미래 청구를 미납으로 포함하지 않는다.
     */
    public Calculation calculateThrough(
            Tenant tenant, LocalDate asOfDate, YearMonth lastBillingMonth, BillingData billingData) {
        PaymentAccountSnapshot account = toPaymentAccount(tenant, billingData);
        OutstandingCalculation calculation =
                paymentRuleEngine.calculateOutstanding(account, asOfDate, lastBillingMonth);
        return toCalculation(calculation);
    }

    /** 장기 미납과 함께 납부일 당일 회차도 수납할 수 있도록 당일까지 도래한 잔액을 계산한다. */
    public Calculation calculateCollectible(Tenant tenant, LocalDate asOfDate, BillingData billingData) {
        PaymentAccountSnapshot account = toPaymentAccount(tenant, billingData);
        OutstandingCalculation calculation =
                paymentRuleEngine.calculateCollectible(account, asOfDate, YearMonth.from(asOfDate));
        return toCalculation(calculation);
    }

    /** 선택 회차도 전체 미정산과 같은 정책 이력으로 다음 주기의 납부일을 판정한다. */
    public BillingSettlement settle(
            Tenant tenant, YearMonth billingMonth, long recordedAmount, LocalDate asOfDate, BillingData billingData) {
        PaymentAccountSnapshot account = toPaymentAccount(tenant, billingData);
        return BillingSettlement.of(account.contract(), account.policies(), billingMonth, recordedAmount, asOfDate);
    }

    /** 선조회한 정책·납부 합계를 엔진 입력으로 바꾸어 각 조회가 같은 청구 조건을 사용하게 한다. */
    private PaymentAccountSnapshot toPaymentAccount(Tenant tenant, BillingData billingData) {
        List<TenantBillingPolicy> sortedPolicies = billingData.billingPolicies().stream()
                .filter(policy -> Objects.equals(policy.getTenantId(), tenant.getTenantId()))
                .sorted(Comparator.comparing(TenantBillingPolicy::getEffectiveFromMonth))
                .toList();
        List<EffectiveBillingTerms> policies = new ArrayList<>();
        TenantBillingPolicy initialPolicy =
                resolveBillingPolicy(tenant, tenant.getBillingAnchorMonth(), sortedPolicies);
        policies.add(initialPolicy.toEffectiveBillingTerms());
        sortedPolicies.stream()
                .map(TenantBillingPolicy::toEffectiveBillingTerms)
                .forEach(policies::add);
        Map<YearMonth, RecordedPaymentSnapshot> payments = billingData.paidAmounts().entrySet().stream()
                .collect(java.util.stream.Collectors.toMap(
                        Map.Entry::getKey,
                        entry -> new RecordedPaymentSnapshot(null, entry.getKey(), entry.getValue(), 0L, 0L)));
        return new PaymentAccountSnapshot(tenant.toBillingContractPeriod(), policies, payments);
    }

    /** 공통 계산 결과를 임차인 조회용 회차 목록으로 변환하며 엔진의 금액·상태를 그대로 보존한다. */
    private Calculation toCalculation(OutstandingCalculation calculation) {
        return new Calculation(calculation.installments().stream()
                .map(installment -> new OutstandingBilling(
                        installment.billingMonth(),
                        installment.dueDate(),
                        installment.status(),
                        installment.rentAmount(),
                        installment.maintenanceAmount(),
                        installment.totalCharge(),
                        installment.paidAmount(),
                        installment.remainingAmount()))
                .toList());
    }

    /** 선조회한 정책 중 청구 월에 적용되는 최신 정책을 찾고, 없으면 임차인의 legacy 청구값을 사용한다. */
    public TenantBillingPolicy resolveBillingPolicy(Tenant tenant, YearMonth billingMonth, BillingData billingData) {
        return resolveBillingPolicy(tenant, billingMonth, billingData.billingPolicies());
    }

    /** 귀속월까지 적용된 가장 최근 청구 정책을 찾는다. 이력이 없는 과거 계약은 임차인의 저장 조건으로 임시 정책을 구성한다. */
    private TenantBillingPolicy resolveBillingPolicy(
            Tenant tenant, YearMonth billingMonth, List<TenantBillingPolicy> billingPolicies) {
        return billingPolicies.stream()
                .filter(policy -> Objects.equals(policy.getTenantId(), tenant.getTenantId()))
                .filter(policy ->
                        !YearMonth.from(policy.getEffectiveFromMonth()).isAfter(billingMonth))
                .max(Comparator.comparing(TenantBillingPolicy::getEffectiveFromMonth))
                .orElseGet(() -> TenantBillingPolicy.builder()
                        .tenantId(tenant.getTenantId())
                        .effectiveFromMonth(tenant.getStartDate().withDayOfMonth(1))
                        .rentPrice(tenant.getRentPrice())
                        .maintenanceFee(tenant.getMaintenanceFee())
                        .paymentDay(tenant.getPaymentDay())
                        .billingTiming(tenant.getBillingTiming())
                        .rentBillingCycle(tenant.getRentBillingCycle())
                        .build());
    }

    /** 한 임차인에 대해 bulk 조회한 입력 데이터다. 납부 금액은 청구 월별 합계를 받는다. */
    public record BillingData(List<TenantBillingPolicy> billingPolicies, Map<YearMonth, Long> paidAmounts) {

        public BillingData {
            billingPolicies = List.copyOf(billingPolicies);
            paidAmounts = Map.copyOf(paidAmounts);
        }

        /** 청구·납부 이력이 없는 임차인도 같은 계산 흐름에 넣을 수 있도록 빈 자료를 제공한다. */
        public static BillingData empty() {
            return new BillingData(List.of(), Map.of());
        }
    }

    /** 오래된 순서로 정렬된 미정산 청구 월과 그 합계다. */
    public record Calculation(List<OutstandingBilling> outstandingBillings) {

        public Calculation {
            outstandingBillings = List.copyOf(outstandingBillings);
        }

        /** 시간순으로 계산된 미납 목록의 첫 회차를 반환해 대표 연체일과 미납 안내의 기준을 제공한다. */
        public Optional<OutstandingBilling> oldest() {
            return outstandingBillings.stream().findFirst();
        }

        /** 각 회차의 남은 금액을 합쳐 부분 납부가 반영된 총 미수금을 구한다. */
        public long totalOutstandingAmount() {
            return outstandingBillings.stream()
                    .mapToLong(OutstandingBilling::remainingAmount)
                    .sum();
        }
    }

    /** 한 청구 월의 납부 예정일과 정산 상태다. 금액은 그 월에 적용된 정책 스냅샷이다. */
    public record OutstandingBilling(
            YearMonth billingMonth,
            LocalDate dueDate,
            TenantCollectionStatus status,
            long rentAmount,
            long maintenanceFee,
            long totalCharge,
            long paidAmount,
            long remainingAmount) {}
}
