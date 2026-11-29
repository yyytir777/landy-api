package com.landy.core.rental.tenant.domain.entity;

import java.time.LocalDate;
import java.time.YearMonth;
import java.util.List;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import lombok.AccessLevel;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;

import com.landy.core.global.entity.BaseEntity;
import com.landy.core.rental.billing.domain.BillingContractPeriod;
import com.landy.core.rental.billing.domain.BillingRule;
import com.landy.core.rental.billing.domain.BillingSettlement;
import com.landy.core.rental.billing.domain.BillingTerms;
import com.landy.core.rental.billing.domain.EffectiveBillingTerms;
import com.landy.core.rental.tenant.domain.type.BillingCycle;
import com.landy.core.rental.tenant.domain.type.BillingTiming;
import com.landy.core.rental.tenant.domain.type.ChargeLine;

@Entity
@Table(name = "tenant_billing_policies")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class TenantBillingPolicy extends BaseEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "tenant_billing_policy_id")
    private Long tenantBillingPolicyId;

    @Column(name = "tenant_id", nullable = false)
    private Long tenantId;

    @Column(name = "effective_from_month", nullable = false)
    private LocalDate effectiveFromMonth;

    /** 회차당 임대료다. 월 주기면 월세, 기간 일시납이면 계약 총액이다. */
    @Column(name = "rent_price", nullable = false)
    private Long rentPrice;

    @Column(name = "maintenance_fee", nullable = false)
    private Long maintenanceFee;

    @Column(name = "payment_day", nullable = false)
    private Integer paymentDay;

    /** 이 정책의 귀속월부터 적용할 청구 시점이며 paymentDay와 결합해 due date를 결정한다. */
    @Enumerated(EnumType.STRING)
    @Column(name = "billing_timing", nullable = false, length = 32)
    private BillingTiming billingTiming;

    /** 임대료 청구 주기다. 청구 시점과 마찬가지로 계약 등록 후 바뀌지 않는다. */
    @Enumerated(EnumType.STRING)
    @Column(name = "rent_billing_cycle", nullable = false, length = 16)
    private BillingCycle rentBillingCycle;

    @Builder
    private TenantBillingPolicy(
            final Long tenantId,
            final LocalDate effectiveFromMonth,
            final Long rentPrice,
            final Long maintenanceFee,
            final Integer paymentDay,
            final BillingTiming billingTiming,
            final BillingCycle rentBillingCycle) {
        this.tenantId = tenantId;
        this.effectiveFromMonth = effectiveFromMonth.withDayOfMonth(1);
        this.rentPrice = rentPrice;
        this.maintenanceFee = maintenanceFee != null ? maintenanceFee : 0L;
        this.paymentDay = paymentDay;
        this.billingTiming = billingTiming != null ? billingTiming : BillingTiming.PREPAID;
        this.rentBillingCycle = rentBillingCycle != null ? rentBillingCycle : BillingCycle.MONTHLY;
    }

    /**
     * 이 귀속월에 청구가 발생하는 라인만 파생한다. 월세 계약은 귀속월 안의 납부 기준일이 계약 기간 안일 때 청구한다.
     * 연세 계약은 계약 시작일을 기준으로 임대료는 시작월에 한 번, 관리비는 매월 회차가 시작될 때 전액 청구한다. 연
     * 주기의 첫 회차 시작일은 계약 시작일이라 월중 시작 계약에서 납부일이 시작일보다 일러도 첫 임대료와 관리비가 빠지지
     * 않는다. 종료일 이후 시작하는 회차는 청구하지 않아 1년 계약은 임대료 1회, 관리비 12회다. 일할 계산은 하지 않는다.
     */
    public List<ChargeLine> billableChargeLines(Tenant tenant, YearMonth billingMonth) {
        BillingContractPeriod contractPeriod = tenant.toBillingContractPeriod();
        BillingTerms billingTerms = toBillingTerms();
        return BillingRule.billableChargeLines(contractPeriod, billingTerms, billingMonth);
    }

    public long getTotalChargeFor(Tenant tenant, YearMonth billingMonth) {
        return billableChargeLines(tenant, billingMonth).stream()
                // 관리비가 별도 청구되는 연세의 경우, 계약 조건만 가지고는 해당 회차의 청구 금액을 알 수 없다 (임대료 + 관리비를 단순히 더하면 안 됨)
                .mapToLong(ChargeLine::amount)
                .sum();
    }

    public LocalDate calculateBillingReferenceDate(YearMonth billingMonth) {
        BillingTerms billingTerms = toBillingTerms();
        return BillingRule.calculateBillingReferenceDate(billingTerms, billingMonth);
    }

    public LocalDate calculateDueDate(YearMonth billingMonth) {
        return billingTiming.calculateDueDate(billingMonth, paymentDay, rentBillingCycle);
    }

    /**
     * 연 주기 선불의 첫 회차는 귀속월 납부일이 계약 시작일보다 이를 수 있다(월중 시작 + 이른 납부일).
     * 계약도 시작하기 전에 납부 예정·연체가 되지 않도록 납부 예정일을 계약 시작일로 클램프한다.
     * 이후 관리비 회차의 납부일은 원래 paymentDay를 그대로 적용한다.
     */
    public LocalDate calculateDueDate(Tenant tenant, YearMonth billingMonth) {
        BillingContractPeriod contractPeriod = tenant.toBillingContractPeriod();
        BillingTerms billingTerms = toBillingTerms();
        return BillingRule.calculateDueDate(contractPeriod, billingTerms, billingMonth);
    }

    /** 귀속월 청구액에 납부액을 결합해 건물 요약·청구 이력과 같은 규칙으로 회차의 수납 상태를 계산한다. */
    public BillingSettlement settle(Tenant tenant, YearMonth billingMonth, long recordedAmount, LocalDate asOfDate) {
        BillingContractPeriod contractPeriod = tenant.toBillingContractPeriod();
        BillingTerms billingTerms = toBillingTerms();
        return BillingSettlement.of(contractPeriod, billingTerms, billingMonth, recordedAmount, asOfDate);
    }

    public void update(Long rentPrice, Long maintenanceFee, Integer paymentDay) {
        BillingTerms.validateAmounts(rentPrice, maintenanceFee);
        this.rentPrice = rentPrice;
        this.maintenanceFee = maintenanceFee != null ? maintenanceFee : 0L;
        this.paymentDay = paymentDay;
    }

    public BillingTerms toBillingTerms() {
        return new BillingTerms(rentPrice, maintenanceFee, paymentDay, billingTiming, rentBillingCycle);
    }

    public EffectiveBillingTerms toEffectiveBillingTerms() {
        BillingTerms billingTerms = toBillingTerms();
        return new EffectiveBillingTerms(tenantBillingPolicyId, effectiveFromMonth, billingTerms);
    }
}
