package com.landy.admin.implementation;

import java.time.Clock;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Component;

import lombok.RequiredArgsConstructor;

import com.landy.admin.domain.billing.AdminEffectiveBillingTerms;
import com.landy.admin.domain.billing.AdminInitialPaymentHistory;
import com.landy.admin.domain.billing.AdminPaymentDraft;
import com.landy.admin.domain.entity.AdminPayment;
import com.landy.admin.domain.entity.AdminTenant;
import com.landy.admin.domain.entity.AdminTenantBillingPolicy;
import com.landy.admin.global.config.AdminClockConfig;
import com.landy.admin.global.exception.AdminErrorCode;
import com.landy.admin.global.exception.AdminException;
import com.landy.admin.infra.persistence.AdminConstraintViolationClassifier;
import com.landy.admin.infra.persistence.AdminPaymentRepository;
import com.landy.admin.infra.persistence.AdminTenantRepository;

/**
 * 관리자가 등록한 계약의 지난 회차 납부 이력을 최대 120개월까지 적재한다. 과거 이력 적재는 신규 납부 확인 알림을 만들지 않는다.
 *
 * <p>사용자 앱이 직접 등록한 계약과 같은 납부 행이 생겨야 미납·청구 이력이 같게 보인다. 계산 입력(계약 기본 조건 + 저장된 정책 이력,
 * 한국 시간 오늘)과 저장 순서·중복 처리는 사용자 경로의 초기 납부 적재와 같다.
 */
@Component
@RequiredArgsConstructor
public class AdminInitialPaymentHistoryWriter {

    private static final int MAX_INITIAL_PAYMENT_HISTORY_MONTHS = 120;
    private static final String PAYMENT_DEDUP_INDEX_NAME = "ux_payments_tenant_billing_month";

    private final AdminTenantRepository adminTenantRepository;
    private final AdminTenantBillingPolicyManager adminTenantBillingPolicyManager;
    private final AdminPaymentRepository adminPaymentRepository;
    private final AdminConstraintViolationClassifier adminConstraintViolationClassifier;

    @Qualifier(AdminClockConfig.ADMIN_CLOCK) private final Clock clock;

    /**
     * 저장된 계약을 다시 읽어 소유자를 확인하고, 계약 기본 조건과 저장된 정책 이력으로 오늘 이전에 납부일이 지난 회차를 계산해 한 번에
     * 저장한다. 만들 회차가 없으면 저장하지 않는다.
     */
    public void createInitialPaymentHistory(Long userId, Long tenantId) {
        AdminTenant tenant = adminTenantRepository
                .findByTenantIdAndDeletedAtIsNull(tenantId)
                .orElseThrow(() -> AdminException.of(AdminErrorCode.TENANT_NOT_FOUND));
        if (!Objects.equals(tenant.getUserId(), userId)) {
            throw AdminException.of(AdminErrorCode.TENANT_FORBIDDEN);
        }
        List<AdminTenantBillingPolicy> policyHistory = adminTenantBillingPolicyManager.getBillingPolicyHistory(tenant);
        List<AdminPaymentDraft> initialDrafts = AdminInitialPaymentHistory.calculate(
                tenant.toBillingContractPeriod(),
                effectiveTerms(tenant, policyHistory),
                LocalDate.now(clock),
                MAX_INITIAL_PAYMENT_HISTORY_MONTHS);
        List<AdminPayment> initialPayments = initialDrafts.stream()
                .map(draft -> toPayment(userId, tenantId, draft))
                .toList();
        saveInitialPayments(initialPayments);
    }

    /**
     * 계약 기본 조건(정책 ID 없음, 계약 시작월)을 맨 앞에 두고 저장된 정책 이력을 이어 붙인다. 같은 적용월이면 저장된 정책이 이긴다.
     */
    private List<AdminEffectiveBillingTerms> effectiveTerms(
            AdminTenant tenant, List<AdminTenantBillingPolicy> policyHistory) {
        List<AdminEffectiveBillingTerms> terms = new ArrayList<>();
        terms.add(AdminTenantBillingPolicy.builder()
                .tenantId(tenant.getTenantId())
                .effectiveFromMonth(tenant.getStartDate().withDayOfMonth(1))
                .rentPrice(tenant.getRentPrice())
                .maintenanceFee(tenant.getMaintenanceFee())
                .paymentDay(tenant.getPaymentDay())
                .billingTiming(tenant.getBillingTiming())
                .rentChargeFrequency(tenant.getRentChargeFrequency())
                .build()
                .toEffectiveBillingTerms());
        policyHistory.stream()
                .map(AdminTenantBillingPolicy::toEffectiveBillingTerms)
                .forEach(terms::add);
        return terms;
    }

    /** 초안에 사용자·임차인 소속을 붙여 저장 엔티티로 바꾼다. 귀속월은 DB의 월초 날짜 표현을 쓴다. */
    private AdminPayment toPayment(Long userId, Long tenantId, AdminPaymentDraft draft) {
        return AdminPayment.builder()
                .userId(userId)
                .tenantId(tenantId)
                .billingMonth(draft.billingMonth().atDay(1))
                .paidAt(draft.paidAt())
                .amount(draft.amount())
                .rentAmount(draft.rentAmount())
                .maintenanceAmount(draft.maintenanceAmount())
                .paymentSource(draft.paymentSource())
                .build();
    }

    /** 초기 납부를 함께 저장하고 즉시 flush해 납부 중복 인덱스 위반만 중복 오류로 바꾼다. 다른 무결성 오류는 원인을 보존한다. */
    private void saveInitialPayments(List<AdminPayment> payments) {
        if (payments.isEmpty()) {
            return;
        }
        try {
            adminPaymentRepository.saveAllAndFlush(payments);
        } catch (DataIntegrityViolationException exception) {
            if (adminConstraintViolationClassifier.matches(exception, PAYMENT_DEDUP_INDEX_NAME)) {
                throw AdminException.of(AdminErrorCode.PAYMENT_DUPLICATED);
            }
            throw exception;
        }
    }
}
