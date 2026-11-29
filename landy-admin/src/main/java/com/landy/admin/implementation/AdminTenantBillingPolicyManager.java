package com.landy.admin.implementation;

import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.YearMonth;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Component;

import lombok.RequiredArgsConstructor;

import com.landy.admin.domain.billing.AdminBillingContractPeriod;
import com.landy.admin.domain.billing.AdminBillingRule;
import com.landy.admin.domain.billing.AdminBillingTerms;
import com.landy.admin.domain.billing.AdminChargeType;
import com.landy.admin.domain.entity.AdminPayment;
import com.landy.admin.domain.entity.AdminTenant;
import com.landy.admin.domain.entity.AdminTenantBillingPolicy;
import com.landy.admin.domain.type.AdminRentChargeFrequency;
import com.landy.admin.global.config.AdminClockConfig;
import com.landy.admin.global.exception.AdminErrorCode;
import com.landy.admin.global.exception.AdminException;
import com.landy.admin.infra.persistence.AdminPaymentRepository;
import com.landy.admin.infra.persistence.AdminTenantBillingPolicyRepository;
import com.landy.admin.infra.persistence.AdminTenantRepository;

/**
 * 관리자 계약 등록·수정의 임대료·관리비·납부일을 월별 정책 이력으로 기록해 과거 청구 회차를 보존한다.
 *
 * <p>사용자 경로의 청구·미납 계산이 이 이력을 그대로 읽으므로 최초 정책의 모양과 변경 적용월 판정은 사용자 경로와 같아야 한다.
 * 청구 시점·주기는 계약 등록 이후 바뀌지 않으며 새 정책에도 계약 값을 그대로 보존한다. 호출자는 임차인 행 잠금을 보유한다.
 */
@Component
@RequiredArgsConstructor
public class AdminTenantBillingPolicyManager {

    private final AdminTenantBillingPolicyRepository adminTenantBillingPolicyRepository;
    private final AdminPaymentRepository adminPaymentRepository;
    private final AdminTenantRepository adminTenantRepository;

    @Qualifier(AdminClockConfig.ADMIN_CLOCK) private final Clock clock;

    /** 임차인 등록 시 계약 시작월부터 적용할 최초 청구 정책을 저장해 이후 월별 계산의 기준 이력을 만든다. */
    public AdminTenantBillingPolicy createInitialPolicy(AdminTenant tenant) {
        AdminBillingTerms.validateAmounts(tenant.getRentPrice(), tenant.getMaintenanceFee());
        YearMonth initialMonth = YearMonth.from(tenant.getStartDate());
        AdminTenantBillingPolicy initialPolicy = createPolicy(
                tenant, initialMonth, tenant.getRentPrice(), tenant.getMaintenanceFee(), tenant.getPaymentDay());
        return adminTenantBillingPolicyRepository.save(initialPolicy);
    }

    /**
     * 변경 조건을 이번 귀속월에 적용할 수 있을 때만 당월 정책을 교체하고, 아니면 다음 달부터 적용한다. 당월 납부 예정일이 바뀌기 전과
     * 후 모두 오늘 뒤이고, 당월 납부가 없고, 바뀌기 전후 기준일이 모두 계약 기간 안일 때만 당월에 적용한다. 계약 기간은 이미 수정된
     * 임차인 값으로 판정한다.
     */
    public YearMonth updateBillingPolicy(AdminTenant tenant, Long rentPrice, Long maintenanceFee, Integer paymentDay) {
        AdminBillingTerms.validateAmounts(rentPrice, maintenanceFee);
        if (tenant.getRentChargeFrequency() == AdminRentChargeFrequency.ONE_TIME) {
            validateOneTimeChange(tenant, rentPrice, maintenanceFee, paymentDay, tenant.getEndDate());
            return updateOneTimeBillingPolicy(tenant, rentPrice, maintenanceFee, paymentDay, tenant.getEndDate());
        }
        LocalDate today = LocalDate.now(clock);
        YearMonth currentMonth = YearMonth.from(today);
        AdminTenantBillingPolicy currentPolicy = getBillingPolicy(tenant.getTenantId(), currentMonth);
        List<AdminPayment> currentPayments = getPayments(tenant, currentMonth);
        LocalDate currentDueDate = currentPolicy.calculateDueDate(currentMonth);
        LocalDate changedDueDate = currentPolicy
                .getBillingTiming()
                .calculateDueDate(currentMonth, paymentDay, currentPolicy.getRentChargeFrequency());
        LocalDate currentReferenceDate = currentPolicy.calculateBillingReferenceDate(currentMonth);
        LocalDate changedReferenceDate =
                currentPolicy.getBillingTiming().calculateBillingReferenceDate(currentMonth, paymentDay);
        // 납부 예정일은 timing을 반영하되, 계약 포함 여부는 귀속월 안의 reference date로 판정한다.
        boolean currentMonthApplicable = currentDueDate.isAfter(today)
                && changedDueDate.isAfter(today)
                && currentPayments.isEmpty()
                && tenant.isInContract(currentReferenceDate)
                && tenant.isInContract(changedReferenceDate);
        YearMonth effectiveMonth = currentMonthApplicable ? currentMonth : currentMonth.plusMonths(1);

        replacePoliciesFrom(tenant, effectiveMonth, rentPrice, maintenanceFee, paymentDay);
        return effectiveMonth;
    }

    /** 최초 납기를 판단할 때 실제 함께 변경하는 월 조건만 반영하고 예약된 Tenant 표시값은 최초 조건으로 취급하지 않는다. */
    public void validateOneTimeChange(
            AdminTenant tenant, Long rentPrice, Long maintenanceFee, Integer paymentDay, LocalDate endDate) {
        if (tenant.getRentChargeFrequency() != AdminRentChargeFrequency.ONE_TIME) return;
        AdminTenantBillingPolicy initial =
                getBillingPolicy(tenant.getTenantId(), YearMonth.from(tenant.getStartDate()));
        if (!Objects.equals(rentPrice, tenant.getRentPrice())) {
            YearMonth firstMonth = YearMonth.from(tenant.getStartDate());
            LocalDate oldDue = AdminBillingRule.calculateDueDate(
                    tenant.toBillingContractPeriod(), initial.toBillingTerms(), firstMonth);
            boolean recurringChanged = !Objects.equals(maintenanceFee, tenant.getMaintenanceFee())
                    || !Objects.equals(paymentDay, tenant.getPaymentDay());
            AdminBillingTerms changed = new AdminBillingTerms(
                    rentPrice,
                    recurringChanged ? maintenanceFee : initial.getMaintenanceFee(),
                    recurringChanged ? paymentDay : initial.getPaymentDay(),
                    initial.getBillingTiming(),
                    initial.getRentChargeFrequency());
            LocalDate changedDue =
                    AdminBillingRule.calculateDueDate(tenant.toBillingContractPeriod(), changed, firstMonth);
            LocalDate today = LocalDate.now(clock);
            if (!oldDue.isAfter(today)
                    || !changedDue.isAfter(today)
                    || !getPayments(tenant, firstMonth).isEmpty()) {
                throw AdminException.of(AdminErrorCode.TENANT_ONE_TIME_RENT_CHANGE_NOT_ALLOWED);
            }
        }
        if (endDate == null || tenant.getEndDate() == null || !endDate.isBefore(tenant.getEndDate())) return;
        AdminBillingContractPeriod shortened = new AdminBillingContractPeriod(tenant.getStartDate(), endDate);
        Set<YearMonth> paidMonths =
                adminPaymentRepository.findAllByTenantIdAndDeletedAtIsNull(tenant.getTenantId()).stream()
                        .map(payment -> YearMonth.from(payment.getBillingMonth()))
                        .collect(Collectors.toSet());
        List<AdminTenantBillingPolicy> history = getBillingPolicyHistory(tenant);
        LocalDate today = LocalDate.now(clock);
        YearMonth lastMonth = YearMonth.from(tenant.getEndDate());
        for (YearMonth month = YearMonth.from(tenant.getStartDate());
                !month.isAfter(lastMonth);
                month = month.plusMonths(1)) {
            LocalDate billingDate = month.atDay(1);
            AdminBillingTerms terms = history.stream()
                    .filter(policy -> !policy.getEffectiveFromMonth().isAfter(billingDate))
                    .max(Comparator.comparing(AdminTenantBillingPolicy::getEffectiveFromMonth))
                    .map(AdminTenantBillingPolicy::toBillingTerms)
                    .orElse(initial.toBillingTerms());
            boolean hadMaintenance =
                    AdminBillingRule.billableChargeLines(tenant.toBillingContractPeriod(), terms, month).stream()
                            .anyMatch(line -> line.chargeType() == AdminChargeType.MAINTENANCE && line.amount() > 0L);
            boolean keepsMaintenance = AdminBillingRule.billableChargeLines(shortened, terms, month).stream()
                    .anyMatch(line -> line.chargeType() == AdminChargeType.MAINTENANCE && line.amount() > 0L);
            if (hadMaintenance
                    && !keepsMaintenance
                    && (paidMonths.contains(month)
                            || !AdminBillingRule.calculateDueDate(tenant.toBillingContractPeriod(), terms, month)
                                    .isAfter(today))) {
                throw AdminException.of(AdminErrorCode.TENANT_BILLING_HISTORY_CONFLICT);
            }
        }
    }

    /** 최초 총액과 이후 월 관리비를 분리해 정정하며 총액만 바뀌면 예약 관리비·납부일을 보존한다. */
    public YearMonth updateOneTimeBillingPolicy(
            AdminTenant tenant, Long rentPrice, Long maintenanceFee, Integer paymentDay, LocalDate endDate) {
        YearMonth firstMonth = YearMonth.from(tenant.getStartDate());
        AdminTenantBillingPolicy initial = getBillingPolicy(tenant.getTenantId(), firstMonth);
        boolean rentChanged = !Objects.equals(tenant.getRentPrice(), rentPrice);
        boolean recurringChanged = !Objects.equals(tenant.getMaintenanceFee(), maintenanceFee)
                || !Objects.equals(tenant.getPaymentDay(), paymentDay);
        if (rentChanged) {
            Long initialMaintenanceFee = recurringChanged ? maintenanceFee : initial.getMaintenanceFee();
            Integer initialPaymentDay = recurringChanged ? paymentDay : initial.getPaymentDay();
            AdminBillingTerms.validateAmounts(rentPrice, initialMaintenanceFee);
            List<AdminTenantBillingPolicy> history = getBillingPolicyHistory(tenant);
            for (AdminTenantBillingPolicy policy : history) {
                if (!Objects.equals(policy.getEffectiveFromMonth(), initial.getEffectiveFromMonth())) {
                    AdminBillingTerms.validateAmounts(rentPrice, policy.getMaintenanceFee());
                }
            }
            initial.update(rentPrice, initialMaintenanceFee, initialPaymentDay);
            adminTenantBillingPolicyRepository.save(initial);
            for (AdminTenantBillingPolicy policy : history) {
                if (!Objects.equals(policy.getEffectiveFromMonth(), initial.getEffectiveFromMonth())) {
                    policy.update(rentPrice, policy.getMaintenanceFee(), policy.getPaymentDay());
                }
            }
            if (recurringChanged) return firstMonth;
        }
        if (!recurringChanged) return firstMonth;
        LocalDate today = LocalDate.now(clock);
        YearMonth currentMonth = YearMonth.from(today);
        AdminBillingContractPeriod targetPeriod = new AdminBillingContractPeriod(tenant.getStartDate(), endDate);
        YearMonth candidateMonth = currentMonth.isBefore(firstMonth) ? firstMonth : currentMonth;
        AdminTenantBillingPolicy current = getBillingPolicy(tenant.getTenantId(), candidateMonth);
        AdminBillingTerms changed = new AdminBillingTerms(
                rentPrice, maintenanceFee, paymentDay, current.getBillingTiming(), current.getRentChargeFrequency());
        // 현재 관리비가 0원이어도 계약의 월 회차는 존재한다. 사용자 경로와 같은 기간 기준으로 판정한다.
        boolean billable = AdminBillingRule.isContractPeriodBillable(targetPeriod, candidateMonth);
        boolean currentApplicable = billable
                && getPayments(tenant, candidateMonth).isEmpty()
                && AdminBillingRule.calculateDueDate(targetPeriod, current.toBillingTerms(), candidateMonth)
                        .isAfter(today)
                && AdminBillingRule.calculateDueDate(targetPeriod, changed, candidateMonth)
                        .isAfter(today);
        if (currentApplicable && candidateMonth.equals(firstMonth)) {
            initial.update(rentPrice, maintenanceFee, paymentDay);
            adminTenantBillingPolicyRepository.save(initial);
            return firstMonth;
        }
        YearMonth effectiveMonth = currentApplicable ? candidateMonth : candidateMonth.plusMonths(1);
        if (!AdminBillingRule.isContractPeriodBillable(targetPeriod, effectiveMonth)) {
            throw AdminException.of(AdminErrorCode.TENANT_BILLING_MONTH_OUTSIDE_CONTRACT);
        }
        replacePoliciesFrom(tenant, effectiveMonth, rentPrice, maintenanceFee, paymentDay);
        return effectiveMonth;
    }

    /** 초기 납부 계산에 전달할 활성 청구 정책 이력을 적용월 오래된 순으로 반환한다. */
    public List<AdminTenantBillingPolicy> getBillingPolicyHistory(AdminTenant tenant) {
        List<AdminTenantBillingPolicy> billingPolicies =
                adminTenantBillingPolicyRepository.findAllByTenantIdInAndDeletedAtIsNull(List.of(tenant.getTenantId()));
        return billingPolicies.stream()
                .sorted(Comparator.comparing(AdminTenantBillingPolicy::getEffectiveFromMonth))
                .toList();
    }

    /** 조회 귀속월 이전에 적용된 최신 청구 정책을 찾고, 이력이 없는 기존 계약은 저장된 계약 조건으로 계산을 이어간다. */
    private AdminTenantBillingPolicy getBillingPolicy(Long tenantId, YearMonth billingMonth) {
        return adminTenantBillingPolicyRepository
                .findFirstByTenantIdAndEffectiveFromMonthLessThanEqualAndDeletedAtIsNullOrderByEffectiveFromMonthDesc(
                        tenantId, billingMonth.atDay(1))
                .orElseGet(() -> createLegacyFallbackPolicy(tenantId));
    }

    /**
     * 정책 이력이 없는 기존 계약을 다시 조회해 저장하지 않는 계산용 대체 정책을 만든다. 같은 영속성 컨텍스트의 임차인을 읽으므로
     * 이번 수정이 이미 반영된 계약 조건이 쓰인다. 임차인도 없으면 정책 누락 오류다.
     */
    private AdminTenantBillingPolicy createLegacyFallbackPolicy(Long tenantId) {
        AdminTenant tenant = adminTenantRepository
                .findByTenantIdAndDeletedAtIsNull(tenantId)
                .orElseThrow(() -> AdminException.of(AdminErrorCode.TENANT_BILLING_POLICY_NOT_FOUND));
        return createPolicy(
                tenant,
                YearMonth.from(tenant.getStartDate()),
                tenant.getRentPrice(),
                tenant.getMaintenanceFee(),
                tenant.getPaymentDay());
    }

    // 배분이 저장된 납부가 하나라도 있으면 그 원장과 청구 조건이 어긋나지 않도록 변경 정책을 다음 달부터 적용한다.
    /** 청구 조건 변경 대상 월의 실제 납부를 읽어 이미 납부된 금액을 고려한 변경 정책 판단에 사용한다. */
    private List<AdminPayment> getPayments(AdminTenant tenant, YearMonth billingMonth) {
        return adminPaymentRepository.findAllByUserIdAndTenantIdAndBillingMonthAndDeletedAtIsNull(
                tenant.getUserId(), tenant.getTenantId(), billingMonth.atDay(1));
    }

    /** 적용월의 청구 조건을 갱신하고 그 이후 예약된 정책을 soft delete해 이번 변경부터 하나의 연속된 조건이 적용되게 한다. */
    private void replacePoliciesFrom(
            AdminTenant tenant, YearMonth effectiveMonth, Long rentPrice, Long maintenanceFee, Integer paymentDay) {
        LocalDate effectiveDate = effectiveMonth.atDay(1);
        // 더 먼 미래에 예약된 정책은 이번 변경으로 덮어쓰므로 이력에서 제외한다.
        adminTenantBillingPolicyRepository
                .findAllByTenantIdAndEffectiveFromMonthGreaterThanAndDeletedAtIsNullOrderByEffectiveFromMonthAsc(
                        tenant.getTenantId(), effectiveDate)
                .forEach(policy -> policy.markDeleted(LocalDateTime.now(clock)));
        AdminTenantBillingPolicy policy = adminTenantBillingPolicyRepository
                .findByTenantIdAndEffectiveFromMonthAndDeletedAtIsNull(tenant.getTenantId(), effectiveDate)
                .orElseGet(() -> createPolicy(tenant, effectiveMonth, rentPrice, maintenanceFee, paymentDay));
        policy.update(rentPrice, maintenanceFee, paymentDay);
        adminTenantBillingPolicyRepository.save(policy);
    }

    /** 임차인 계약의 청구 시점·주기를 유지하며 특정 적용월의 정책 객체를 만든다. 대체 정책도 쓰므로 저장과 금액 검증은 호출자가 맡는다. */
    private AdminTenantBillingPolicy createPolicy(
            AdminTenant tenant, YearMonth effectiveMonth, Long rentPrice, Long maintenanceFee, Integer paymentDay) {
        return AdminTenantBillingPolicy.builder()
                .tenantId(tenant.getTenantId())
                .effectiveFromMonth(effectiveMonth.atDay(1))
                .rentPrice(rentPrice)
                .maintenanceFee(maintenanceFee)
                .paymentDay(paymentDay)
                .billingTiming(tenant.getBillingTiming())
                .rentChargeFrequency(tenant.getRentChargeFrequency())
                .build();
    }
}
