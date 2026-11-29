package com.landy.core.rental.tenant.implementation;

import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.YearMonth;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import lombok.RequiredArgsConstructor;

import com.landy.core.rental.billing.domain.BillingContractPeriod;
import com.landy.core.rental.billing.domain.BillingRule;
import com.landy.core.rental.billing.domain.BillingTerms;
import com.landy.core.rental.payment.domain.entity.Payment;
import com.landy.core.rental.payment.infra.persistence.PaymentRepository;
import com.landy.core.rental.tenant.domain.entity.Tenant;
import com.landy.core.rental.tenant.domain.entity.TenantBillingPolicy;
import com.landy.core.rental.tenant.domain.type.BillingCycle;
import com.landy.core.rental.tenant.domain.type.ChargeType;
import com.landy.core.rental.tenant.infra.persistence.TenantBillingPolicyRepository;
import com.landy.core.rental.tenant.infra.persistence.TenantRepository;
import com.landy.usecases.global.exception.BusinessException;
import com.landy.usecases.global.exception.ErrorCode;

/**
 * 임대료·관리비·납부일 변경을 월별 정책 이력으로 관리해 과거 청구 회차를 보존한다.
 * 청구 시점은 계약 등록 이후 바뀌지 않으며 새 정책에도 기존 값을 그대로 보존한다.
 */
@Component
@Transactional(readOnly = true)
@RequiredArgsConstructor
public class TenantBillingPolicyManager {

    private final TenantBillingPolicyRepository tenantBillingPolicyRepository;
    private final PaymentRepository paymentRepository;
    private final TenantRepository tenantRepository;
    private final Clock clock;

    /** 임차인 등록 시 계약 시작월부터 적용할 최초 청구 정책을 저장해 이후 월별 계산의 기준 이력을 만든다. */
    @Transactional
    public TenantBillingPolicy createInitialPolicy(Tenant tenant) {
        BillingTerms.validateAmounts(tenant.getRentPrice(), tenant.getMaintenanceFee());
        YearMonth initialMonth = YearMonth.from(tenant.getStartDate());
        TenantBillingPolicy initialPolicy = createPolicy(
                tenant, initialMonth, tenant.getRentPrice(), tenant.getMaintenanceFee(), tenant.getPaymentDay());
        return tenantBillingPolicyRepository.save(initialPolicy);
    }

    /** 변경 조건을 현재 귀속월에 적용할 수 있을 때만 당월 정책을 교체한다. */
    @Transactional
    public YearMonth updateBillingPolicy(Tenant tenant, Long rentPrice, Long maintenanceFee, Integer paymentDay) {
        return updateBillingPolicy(tenant, rentPrice, maintenanceFee, paymentDay, tenant.getEndDate());
    }

    /** 기간과 조건을 함께 바꾸는 요청은 정정 후 기간으로 미래 회차를 판정한다. 원장 단축 검증은 변경 전 기간에서 별도로 한다. */
    @Transactional
    public YearMonth updateBillingPolicy(
            Tenant tenant, Long rentPrice, Long maintenanceFee, Integer paymentDay, LocalDate targetEndDate) {
        BillingTerms.validateAmounts(rentPrice, maintenanceFee);
        if (tenant.getRentBillingCycle() == BillingCycle.ONE_TIME) {
            if (targetEndDate == null) {
                throw BusinessException.of(ErrorCode.TENANT_ONE_TIME_END_DATE_REQUIRED);
            }
            BillingContractPeriod targetPeriod = new BillingContractPeriod(tenant.getStartDate(), targetEndDate);
            return updateOneTimePolicy(tenant, rentPrice, maintenanceFee, paymentDay, targetPeriod);
        }
        LocalDate today = LocalDate.now(clock);
        YearMonth currentMonth = YearMonth.from(today);
        TenantBillingPolicy currentPolicy = getBillingPolicy(tenant.getTenantId(), currentMonth);
        List<Payment> currentPayments = getPayments(tenant, currentMonth);
        LocalDate currentDueDate = currentPolicy.calculateDueDate(currentMonth);
        LocalDate changedDueDate = currentPolicy
                .getBillingTiming()
                .calculateDueDate(currentMonth, paymentDay, currentPolicy.getRentBillingCycle());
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

    /** 일시납 총액은 최초 회차에서 정정하고 월 관리비 변경은 이후 정책으로 분리한다. 호출자는 수정 전 Tenant를 전달한다. */
    private YearMonth updateOneTimePolicy(
            Tenant tenant,
            Long rentPrice,
            Long maintenanceFee,
            Integer paymentDay,
            BillingContractPeriod targetPeriod) {
        YearMonth anchorMonth = tenant.getBillingAnchorMonth();
        YearMonth currentMonth = YearMonth.now(clock);
        LocalDate today = LocalDate.now(clock);
        TenantBillingPolicy initialPolicy = getBillingPolicy(tenant.getTenantId(), anchorMonth);
        boolean rentChanged = !Objects.equals(rentPrice, tenant.getRentPrice());
        boolean monthlyChanged = !Objects.equals(maintenanceFee, tenant.getMaintenanceFee())
                || !Objects.equals(paymentDay, tenant.getPaymentDay());
        if (rentChanged) {
            BillingTerms changedTerms = new BillingTerms(
                    rentPrice,
                    monthlyChanged ? maintenanceFee : initialPolicy.getMaintenanceFee(),
                    monthlyChanged ? paymentDay : initialPolicy.getPaymentDay(),
                    initialPolicy.getBillingTiming(),
                    BillingCycle.ONE_TIME);
            LocalDate existingDueDate = initialPolicy.calculateDueDate(tenant, anchorMonth);
            LocalDate changedDueDate =
                    BillingRule.calculateDueDate(tenant.toBillingContractPeriod(), changedTerms, anchorMonth);
            if (!existingDueDate.isAfter(today)
                    || !changedDueDate.isAfter(today)
                    || !getPayments(tenant, anchorMonth).isEmpty()) {
                throw BusinessException.of(ErrorCode.TENANT_ONE_TIME_RENT_CHANGE_NOT_ALLOWED);
            }
            List<TenantBillingPolicy> history = getBillingPolicyHistory(tenant);
            for (TenantBillingPolicy policy : history) {
                boolean initial = Objects.equals(policy.getEffectiveFromMonth(), initialPolicy.getEffectiveFromMonth());
                BillingTerms.validateAmounts(
                        rentPrice, initial && monthlyChanged ? maintenanceFee : policy.getMaintenanceFee());
            }
            initialPolicy.update(
                    rentPrice,
                    monthlyChanged ? maintenanceFee : initialPolicy.getMaintenanceFee(),
                    monthlyChanged ? paymentDay : initialPolicy.getPaymentDay());
            tenantBillingPolicyRepository.save(initialPolicy);
            for (TenantBillingPolicy policy : history) {
                if (!Objects.equals(policy.getEffectiveFromMonth(), initialPolicy.getEffectiveFromMonth())) {
                    policy.update(rentPrice, policy.getMaintenanceFee(), policy.getPaymentDay());
                }
            }
        }
        if (!monthlyChanged) {
            return anchorMonth;
        }
        YearMonth candidateMonth = currentMonth.isBefore(anchorMonth) ? anchorMonth : currentMonth;
        TenantBillingPolicy currentPolicy = getBillingPolicy(tenant.getTenantId(), candidateMonth);
        BillingTerms changedTerms = new BillingTerms(
                rentPrice, maintenanceFee, paymentDay, currentPolicy.getBillingTiming(), BillingCycle.ONE_TIME);
        LocalDate existingDueDate = currentPolicy.calculateDueDate(tenant, candidateMonth);
        LocalDate changedDueDate =
                BillingRule.calculateDueDate(tenant.toBillingContractPeriod(), changedTerms, candidateMonth);
        // 현재 관리비가 0원이어도 계약의 월 회차는 존재한다. 새 관리비의 적용월을 기존 양수 라인으로 판단하지 않는다.
        boolean billable = BillingRule.isContractPeriodBillable(targetPeriod, candidateMonth);
        boolean applicable = billable
                && existingDueDate.isAfter(today)
                && changedDueDate.isAfter(today)
                && getPayments(tenant, candidateMonth).isEmpty();
        YearMonth effectiveMonth = applicable ? candidateMonth : candidateMonth.plusMonths(1);
        if (applicable && candidateMonth.equals(anchorMonth)) {
            currentPolicy.update(rentPrice, maintenanceFee, paymentDay);
            tenantBillingPolicyRepository.save(currentPolicy);
            return anchorMonth;
        }
        if (!BillingRule.isContractPeriodBillable(targetPeriod, effectiveMonth)) {
            throw BusinessException.of(ErrorCode.TENANT_BILLING_MONTH_OUTSIDE_CONTRACT);
        }
        replacePoliciesFrom(tenant, effectiveMonth, rentPrice, maintenanceFee, paymentDay);
        return effectiveMonth;
    }

    /** 종료일 단축이 이미 도래한 관리비 채무나 납부 회차를 지우지 않게 한다. */
    public void validateContractPeriodChange(Tenant tenant, LocalDate targetEndDate) {
        if (tenant.getRentBillingCycle() != BillingCycle.ONE_TIME
                || targetEndDate == null
                || tenant.getEndDate() == null
                || !targetEndDate.isBefore(tenant.getEndDate())) {
            return;
        }
        List<TenantBillingPolicy> history = getBillingPolicyHistory(tenant);
        Set<YearMonth> paidMonths = paymentRepository
                .findAllByUserIdAndTenantIdInAndDeletedAtIsNull(tenant.getUserId(), List.of(tenant.getTenantId()))
                .stream()
                .map(payment -> YearMonth.from(payment.getBillingMonth()))
                .collect(Collectors.toSet());
        BillingContractPeriod shortened = new BillingContractPeriod(tenant.getStartDate(), targetEndDate);
        LocalDate today = LocalDate.now(clock);
        YearMonth lastMonth = YearMonth.from(tenant.getEndDate());
        for (YearMonth month = tenant.getBillingAnchorMonth(); !month.isAfter(lastMonth); month = month.plusMonths(1)) {
            TenantBillingPolicy policy = resolveBillingPolicy(tenant, history, month);
            boolean wasBillable = policy.billableChargeLines(tenant, month).stream()
                    .anyMatch(line -> line.chargeType() == ChargeType.MAINTENANCE && line.amount() > 0L);
            boolean remainsBillable =
                    BillingRule.billableChargeLines(shortened, policy.toBillingTerms(), month).stream()
                            .anyMatch(line -> line.chargeType() == ChargeType.MAINTENANCE && line.amount() > 0L);
            if (wasBillable
                    && !remainsBillable
                    && (paidMonths.contains(month)
                            || !policy.calculateDueDate(tenant, month).isAfter(today))) {
                throw BusinessException.of(ErrorCode.TENANT_BILLING_HISTORY_CONFLICT);
            }
        }
    }

    /** 조회 귀속월 이전에 적용된 최신 청구 정책을 찾고, 이력이 없는 기존 계약은 저장된 계약 조건으로 계산을 이어간다. */
    public TenantBillingPolicy getBillingPolicy(Long tenantId, YearMonth billingMonth) {
        return tenantBillingPolicyRepository
                .findFirstByTenantIdAndEffectiveFromMonthLessThanEqualAndDeletedAtIsNullOrderByEffectiveFromMonthDesc(
                        tenantId, billingMonth.atDay(1))
                .orElseGet(() -> createLegacyFallbackPolicy(tenantId));
    }

    /** 공통 납부 엔진에 전달할 활성 청구 정책 이력을 오래된 순으로 반환한다. */
    public List<TenantBillingPolicy> getBillingPolicyHistory(Tenant tenant) {
        List<TenantBillingPolicy> billingPolicies =
                tenantBillingPolicyRepository.findAllByTenantIdInAndDeletedAtIsNull(List.of(tenant.getTenantId()));
        return billingPolicies.stream()
                .sorted(Comparator.comparing(TenantBillingPolicy::getEffectiveFromMonth))
                .toList();
    }

    /** 여러 임차인의 정책 이력을 한 번에 조회하고 요청한 귀속월별 유효 정책을 선택한다. */
    public Map<Long, Map<YearMonth, TenantBillingPolicy>> getBillingPolicies(
            List<Tenant> tenants, Map<Long, List<YearMonth>> billingMonthsByTenant) {
        if (tenants.isEmpty()) {
            return Map.of();
        }

        Map<Long, Tenant> tenantsById =
                tenants.stream().collect(Collectors.toMap(Tenant::getTenantId, Function.identity()));
        List<Long> tenantIds = tenants.stream().map(Tenant::getTenantId).toList();
        List<TenantBillingPolicy> billingPolicies =
                tenantBillingPolicyRepository.findAllByTenantIdInAndDeletedAtIsNull(tenantIds);
        Map<Long, List<TenantBillingPolicy>> policyHistories =
                billingPolicies.stream().collect(Collectors.groupingBy(TenantBillingPolicy::getTenantId));
        Map<Long, Map<YearMonth, TenantBillingPolicy>> policiesByTenantId = new LinkedHashMap<>();

        billingMonthsByTenant.forEach((tenantId, billingMonths) -> {
            Tenant tenant = tenantsById.get(tenantId);
            if (tenant == null) {
                throw BusinessException.of(ErrorCode.TENANT_BILLING_POLICY_NOT_FOUND);
            }
            Map<YearMonth, TenantBillingPolicy> policiesByMonth = new LinkedHashMap<>();
            billingMonths.stream()
                    .distinct()
                    .forEach(billingMonth -> policiesByMonth.put(
                            billingMonth,
                            resolveBillingPolicy(
                                    tenant, policyHistories.getOrDefault(tenantId, List.of()), billingMonth)));
            policiesByTenantId.put(tenantId, Map.copyOf(policiesByMonth));
        });

        return Map.copyOf(policiesByTenantId);
    }

    /** 가장 최근 청구 조건 적용월을 응답에 제공한다. 이력이 없으면 활성 임차인의 계약 시작월을 기준으로 삼는다. */
    public YearMonth getLatestPolicyEffectiveMonth(Long tenantId) {
        List<TenantBillingPolicy> billingPolicies =
                tenantBillingPolicyRepository.findAllByTenantIdInAndDeletedAtIsNull(List.of(tenantId));
        return billingPolicies.stream()
                .max(Comparator.comparing(TenantBillingPolicy::getEffectiveFromMonth))
                .map(TenantBillingPolicy::getEffectiveFromMonth)
                .map(YearMonth::from)
                .orElseGet(() -> tenantRepository
                        .findByTenantIdAndDeletedAtIsNull(tenantId)
                        .map(Tenant::getStartDate)
                        .map(YearMonth::from)
                        .orElseThrow(() -> BusinessException.of(ErrorCode.TENANT_BILLING_POLICY_NOT_FOUND)));
    }

    /** 정책 이력이 없는 기존 계약을 다시 조회해 계산용 대체 정책을 만들되, 임차인도 없으면 정책 누락 오류로 처리한다. */
    private TenantBillingPolicy createLegacyFallbackPolicy(Long tenantId) {
        Tenant tenant = tenantRepository
                .findByTenantIdAndDeletedAtIsNull(tenantId)
                .orElseThrow(() -> BusinessException.of(ErrorCode.TENANT_BILLING_POLICY_NOT_FOUND));
        return createLegacyFallbackPolicy(tenant);
    }

    /** 이미 확보한 임차인의 계약 조건으로 저장하지 않는 대체 청구 정책을 구성해 추가 조회를 피한다. */
    private TenantBillingPolicy createLegacyFallbackPolicy(Tenant tenant) {
        return createPolicy(
                tenant,
                YearMonth.from(tenant.getStartDate()),
                tenant.getRentPrice(),
                tenant.getMaintenanceFee(),
                tenant.getPaymentDay());
    }

    /** 일괄 조회한 정책 이력에서 귀속월에 유효한 최신 항목을 고르고 누락 시 계약 조건으로 보완한다. */
    private TenantBillingPolicy resolveBillingPolicy(
            Tenant tenant, List<TenantBillingPolicy> policyHistory, YearMonth billingMonth) {
        LocalDate billingMonthDate = billingMonth.atDay(1);
        return policyHistory.stream()
                .filter(policy -> !policy.getEffectiveFromMonth().isAfter(billingMonthDate))
                .max(Comparator.comparing(TenantBillingPolicy::getEffectiveFromMonth))
                .orElseGet(() -> createLegacyFallbackPolicy(tenant));
    }

    // 배분이 저장된 납부가 하나라도 있으면 그 원장과 청구 조건이 어긋나지 않도록 변경 정책을 다음 달부터 적용한다.
    /** 청구 조건 변경 대상 월의 실제 납부를 읽어 이미 납부된 금액을 고려한 변경 정책 판단에 사용한다. */
    private List<Payment> getPayments(Tenant tenant, YearMonth billingMonth) {
        return paymentRepository.findAllByUserIdAndTenantIdAndBillingMonthAndDeletedAtIsNull(
                tenant.getUserId(), tenant.getTenantId(), billingMonth.atDay(1));
    }

    /** 적용월의 청구 조건을 갱신하고 그 이후 예약된 정책을 soft delete해 이번 변경부터 하나의 연속된 조건이 적용되게 한다. */
    private void replacePoliciesFrom(
            Tenant tenant, YearMonth effectiveMonth, Long rentPrice, Long maintenanceFee, Integer paymentDay) {
        LocalDate effectiveDate = effectiveMonth.atDay(1);
        // 더 먼 미래에 예약된 정책은 이번 변경으로 덮어쓰므로 이력에서 제외한다.
        tenantBillingPolicyRepository
                .findAllByTenantIdAndEffectiveFromMonthGreaterThanAndDeletedAtIsNullOrderByEffectiveFromMonthAsc(
                        tenant.getTenantId(), effectiveDate)
                .forEach(policy -> policy.markDeleted(LocalDateTime.now(clock)));
        TenantBillingPolicy policy = tenantBillingPolicyRepository
                .findByTenantIdAndEffectiveFromMonthAndDeletedAtIsNull(tenant.getTenantId(), effectiveDate)
                .orElseGet(() -> createPolicy(tenant, effectiveMonth, rentPrice, maintenanceFee, paymentDay));
        policy.update(rentPrice, maintenanceFee, paymentDay);
        tenantBillingPolicyRepository.save(policy);
    }

    /** 임차인 계약의 청구 시점·주기를 유지하며 특정 적용월의 정책 객체를 만든다. 조회용 대체 정책도 사용하므로 저장과 금액 상한 검증은 호출자가 맡는다. */
    private TenantBillingPolicy createPolicy(
            Tenant tenant, YearMonth effectiveMonth, Long rentPrice, Long maintenanceFee, Integer paymentDay) {
        // 조회용 legacy fallback도 공유하므로 금액 상한은 생성자가 아닌 정책 쓰기 진입점에서 검증한다.
        return TenantBillingPolicy.builder()
                .tenantId(tenant.getTenantId())
                .effectiveFromMonth(effectiveMonth.atDay(1))
                .rentPrice(rentPrice)
                .maintenanceFee(maintenanceFee)
                .paymentDay(paymentDay)
                .billingTiming(tenant.getBillingTiming())
                .rentBillingCycle(tenant.getRentBillingCycle())
                .build();
    }
}
