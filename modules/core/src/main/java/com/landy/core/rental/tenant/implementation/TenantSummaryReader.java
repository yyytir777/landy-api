package com.landy.core.rental.tenant.implementation;

import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import lombok.RequiredArgsConstructor;

import com.landy.core.rental.billing.domain.BillingSettlement;
import com.landy.core.rental.billing.domain.EffectiveBillingTerms;
import com.landy.core.rental.payment.domain.entity.Payment;
import com.landy.core.rental.payment.infra.persistence.PaymentRepository;
import com.landy.core.rental.tenant.domain.entity.Tenant;
import com.landy.core.rental.tenant.domain.entity.TenantBillingPolicy;
import com.landy.core.rental.tenant.domain.type.TenantCollectionStatus;
import com.landy.core.rental.tenant.infra.persistence.TenantRepository;
import com.landy.usecases.global.exception.BusinessException;
import com.landy.usecases.global.exception.ErrorCode;
import com.landy.usecases.rental.tenant.application.dto.TenantSummaryResponse;

@Component
@Transactional(readOnly = true)
@RequiredArgsConstructor
public class TenantSummaryReader {

    private final TenantRepository tenantRepository;
    private final PaymentRepository paymentRepository;
    private final TenantBillingPolicyManager tenantBillingPolicyManager;
    private final Clock clock;

    /**
     * billingMonth는 선불·후불과 무관하게 임대료가 귀속되는 월이다. 청구 시점은 이 달의 금액이 아니라
     * paymentDueDate가 당월인지 익월인지만 바꾸므로, 요청한 귀속월을 그대로 계산해 응답한다.
     * 응답 금액은 요청한 귀속월의 청구 라인 기준이라 기간 일시납의 시작월 이후은 임대료 0으로 내려간다.
     */
    public TenantSummaryResponse getTenantSummary(Long userId, Long tenantId, YearMonth billingMonth) {
        Tenant tenant = getAccessibleTenant(userId, tenantId);
        TenantBillingPolicy billingPolicy = tenantBillingPolicyManager.getBillingPolicy(tenantId, billingMonth);
        validateBillingMonth(tenant, billingPolicy, billingMonth);

        LocalDateTime calculatedAt = LocalDateTime.now(clock);
        LocalDate today = calculatedAt.toLocalDate();
        long paidAmount = getPaidAmount(userId, tenant, billingMonth);
        List<EffectiveBillingTerms> policyHistory = new ArrayList<>();
        policyHistory.add(billingPolicy.toEffectiveBillingTerms());
        tenantBillingPolicyManager.getBillingPolicyHistory(tenant).stream()
                .map(TenantBillingPolicy::toEffectiveBillingTerms)
                .forEach(policyHistory::add);
        BillingSettlement settlement =
                BillingSettlement.of(tenant.toBillingContractPeriod(), policyHistory, billingMonth, paidAmount, today);
        long statusAmount = settlement.status() == TenantCollectionStatus.PAID
                ? settlement.paidAmount()
                : settlement.remainingAmount();

        return new TenantSummaryResponse(
                tenant.getTenantId(),
                billingMonth.toString(),
                calculatedAt,
                TenantContractMapper.toContract(settlement.status()),
                tenant.getDepositAmount(),
                settlement.rentAmount(),
                settlement.maintenanceAmount(),
                settlement.totalCharge(),
                billingPolicy.getPaymentDay(),
                TenantContractMapper.toContract(billingPolicy.getBillingTiming()),
                TenantContractMapper.toContract(billingPolicy.getRentBillingCycle()),
                settlement.totalCharge() == 0L ? null : settlement.dueDate(),
                settlement.paidAmount(),
                settlement.remainingAmount(),
                statusAmount);
    }

    /** 요약 대상 임차인의 활성 상태와 소유권을 검증해 청구·납부 금액을 본인에게만 제공한다. */
    private Tenant getAccessibleTenant(Long userId, Long tenantId) {
        Tenant tenant = tenantRepository
                .findByTenantIdAndDeletedAtIsNull(tenantId)
                .orElseThrow(() -> BusinessException.of(ErrorCode.TENANT_NOT_FOUND));
        if (!Objects.equals(tenant.getUserId(), userId)) {
            throw BusinessException.of(ErrorCode.TENANT_FORBIDDEN);
        }
        return tenant;
    }

    /** 선택 월과 계약 기간이 겹치거나 실제 청구가 있으면 요약 조회를 허용한다. */
    private void validateBillingMonth(Tenant tenant, TenantBillingPolicy billingPolicy, YearMonth billingMonth) {
        if (!tenant.overlapsContractMonth(billingMonth)
                && billingPolicy.billableChargeLines(tenant, billingMonth).isEmpty()) {
            throw BusinessException.of(ErrorCode.TENANT_BILLING_MONTH_OUTSIDE_CONTRACT);
        }
    }

    // 선택 귀속월의 납부액은 billingMonth로만 집계한다. 언제 입금됐는지(paidAt)는 이 월의 완납 여부와 무관하다.
    /** 사용자·임차인·귀속월에 해당하는 활성 납부액을 합산해 선택월 요약의 기납부 금액을 구한다. */
    private long getPaidAmount(Long userId, Tenant tenant, YearMonth billingMonth) {
        List<Payment> payments = paymentRepository.findAllByUserIdAndTenantIdAndBillingMonthAndDeletedAtIsNull(
                userId, tenant.getTenantId(), billingMonth.atDay(1));
        return payments.stream().mapToLong(Payment::getAmount).sum();
    }
}
