package com.landy.admin.domain.entity;

import java.time.LocalDate;
import java.time.YearMonth;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import org.hibernate.annotations.DynamicUpdate;

import lombok.AccessLevel;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;

import com.landy.admin.domain.billing.AdminBillingRule;
import com.landy.admin.domain.billing.AdminBillingTerms;
import com.landy.admin.domain.billing.AdminEffectiveBillingTerms;
import com.landy.admin.domain.type.AdminBillingTiming;
import com.landy.admin.domain.type.AdminRentChargeFrequency;
import com.landy.admin.global.entity.AdminBaseEntity;

/**
 * 관리자가 계약 등록·수정에서 쓰는 tenant_billing_policies 행이다. 귀속월마다 적용할 금액·납부일 이력이며 사용자 경로의 청구 계산이
 * 이 이력을 그대로 읽는다.
 *
 * <p>적용월은 항상 월초이고 청구 시점·주기는 계약 값을 복사한다. 같은 테이블을 매핑하는 core 엔티티와 테스트 H2 스키마를 함께
 * 만들고 운영은 스키마를 검증만 하므로 컬럼 정의는 core 매핑과 같게 둔다.
 */
@Entity(name = "AdminTenantBillingPolicy")
@Table(name = "tenant_billing_policies")
@DynamicUpdate
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class AdminTenantBillingPolicy extends AdminBaseEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "tenant_billing_policy_id")
    private Long tenantBillingPolicyId;

    @Column(name = "tenant_id", nullable = false)
    private Long tenantId;

    @Column(name = "effective_from_month", nullable = false)
    private LocalDate effectiveFromMonth;

    /** 회차당 임대료다. 월 주기면 월세, 일시납이면 계약 기간 전체 총액이다. */
    @Column(name = "rent_price", nullable = false)
    private Long rentPrice;

    @Column(name = "maintenance_fee", nullable = false)
    private Long maintenanceFee;

    @Column(name = "payment_day", nullable = false)
    private Integer paymentDay;

    @Enumerated(EnumType.STRING)
    @Column(name = "billing_timing", nullable = false, length = 32)
    private AdminBillingTiming billingTiming;

    @Enumerated(EnumType.STRING)
    @Column(name = "rent_billing_cycle", nullable = false, length = 16)
    private AdminRentChargeFrequency rentChargeFrequency;

    /** 적용월을 월초로 맞추고 관리비·청구 시점·주기의 생략값을 사용자 경로와 같은 기본값(0원, 선불, 월 주기)으로 채운다. */
    @Builder
    private AdminTenantBillingPolicy(
            final Long tenantId,
            final LocalDate effectiveFromMonth,
            final Long rentPrice,
            final Long maintenanceFee,
            final Integer paymentDay,
            final AdminBillingTiming billingTiming,
            final AdminRentChargeFrequency rentChargeFrequency) {
        this.tenantId = tenantId;
        this.effectiveFromMonth = effectiveFromMonth.withDayOfMonth(1);
        this.rentPrice = rentPrice;
        this.maintenanceFee = maintenanceFee != null ? maintenanceFee : 0L;
        this.paymentDay = paymentDay;
        this.billingTiming = billingTiming != null ? billingTiming : AdminBillingTiming.PREPAID;
        this.rentChargeFrequency = rentChargeFrequency != null ? rentChargeFrequency : AdminRentChargeFrequency.MONTHLY;
    }

    /** 적용월의 금액·납부일을 바꾼다. 쓰기 진입점이므로 금액 상한을 다시 검증한다. */
    public void update(Long rentPrice, Long maintenanceFee, Integer paymentDay) {
        AdminBillingTerms.validateAmounts(rentPrice, maintenanceFee);
        this.rentPrice = rentPrice;
        this.maintenanceFee = maintenanceFee != null ? maintenanceFee : 0L;
        this.paymentDay = paymentDay;
    }

    /** 이 정책의 청구 시점과 납부일로 계산한 귀속월의 납부 예정일이다. 일시납 첫 회차의 시작일 보정은 적용하지 않는다. */
    public LocalDate calculateDueDate(YearMonth billingMonth) {
        return billingTiming.calculateDueDate(billingMonth, paymentDay, rentChargeFrequency);
    }

    /** 계약 포함 여부를 판정할 귀속월 안의 기준일이다. */
    public LocalDate calculateBillingReferenceDate(YearMonth billingMonth) {
        return AdminBillingRule.calculateBillingReferenceDate(toBillingTerms(), billingMonth);
    }

    public AdminBillingTerms toBillingTerms() {
        return new AdminBillingTerms(rentPrice, maintenanceFee, paymentDay, billingTiming, rentChargeFrequency);
    }

    public AdminEffectiveBillingTerms toEffectiveBillingTerms() {
        return new AdminEffectiveBillingTerms(tenantBillingPolicyId, effectiveFromMonth, toBillingTerms());
    }
}
