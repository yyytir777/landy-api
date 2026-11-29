package com.landy.core.rental.tenant.implementation;

import java.time.LocalDate;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

import org.springframework.stereotype.Component;

import lombok.RequiredArgsConstructor;

import com.landy.core.rental.billing.domain.BillingTerms;
import com.landy.core.rental.billing.domain.EffectiveBillingTerms;
import com.landy.core.rental.payment.application.calculation.PaymentAccountSnapshot;
import com.landy.core.rental.payment.application.calculation.RecordedPaymentSnapshot;
import com.landy.core.rental.payment.domain.entity.Payment;
import com.landy.core.rental.payment.implementation.PaymentResponseMapper;
import com.landy.core.rental.payment.infra.persistence.PaymentRepository;
import com.landy.core.rental.tenant.application.readmodel.TenantBillingHistoryData;
import com.landy.core.rental.tenant.domain.entity.Tenant;
import com.landy.core.rental.tenant.domain.entity.TenantBillingPolicy;
import com.landy.core.rental.tenant.implementation.OldestOutstandingBillingCalculator.BillingData;
import com.landy.core.rental.tenant.infra.persistence.TenantBillingPolicyRepository;
import com.landy.usecases.rental.payment.application.dto.PaymentResponse;

/**
 * 미정산 계산의 입력인 임차인별 청구 정책 이력과 청구 월별 납부 합계를 bulk로 적재한다.
 *
 * <p>알림 배치·건물 요약·임차인 수납 현황·임대 수익 요약이 같은 입력으로 공통 계산 규칙을 호출하도록
 * 조회 경로를 한곳에 모은다. 각자 조회하면 정책 이력을 빠뜨리거나 납부 집계 기준이 갈라져 화면마다 다른
 * 미정산 금액이 나온다.
 *
 * <p>납부는 입금일(paidAt)이 아니라 청구 월로만 합산한다. 그 달을 넘겨 낸 지연 납부도 해당 회차에 반영되어야
 * 이미 낸 달이 연체로 다시 잡히지 않는다.
 */
@Component
@RequiredArgsConstructor
public class TenantBillingDataLoader {

    private final TenantBillingPolicyRepository tenantBillingPolicyRepository;
    private final PaymentRepository paymentRepository;

    /** 청구 월 상한 없이 계약 전 기간의 납부를 적재한다. 단건 수납 현황·알림톡과 탐색 상한이 오늘 하나인 알림 배치가 함께 사용한다. */
    public Map<Long, BillingData> loadAll(Long userId, List<Tenant> tenants) {
        if (tenants.isEmpty()) {
            return Map.of();
        }

        List<Long> tenantIds = toTenantIds(tenants);
        List<TenantBillingPolicy> billingPolicies =
                tenantBillingPolicyRepository.findAllByTenantIdInAndDeletedAtIsNull(tenantIds);
        List<Payment> payments = paymentRepository.findAllByUserIdAndTenantIdInAndDeletedAtIsNull(userId, tenantIds);
        return toBillingDataByTenant(tenants, billingPolicies, payments);
    }

    /**
     * 가장 이른 계약 시작월부터 지정한 청구 월까지의 납부만 적재한다.
     * 선택 월 이후의 납부는 그 월의 정산 판정에 쓰이지 않으므로 조회 범위에서 제외한다.
     */
    public Map<Long, BillingData> loadThrough(Long userId, List<Tenant> tenants, YearMonth lastBillingMonth) {
        if (tenants.isEmpty()) {
            return Map.of();
        }

        List<Long> tenantIds = toTenantIds(tenants);
        LocalDate from = tenants.stream()
                .map(Tenant::getStartDate)
                .min(LocalDate::compareTo)
                .orElseThrow()
                .withDayOfMonth(1);
        List<TenantBillingPolicy> billingPolicies =
                tenantBillingPolicyRepository.findAllByTenantIdInAndDeletedAtIsNull(tenantIds);
        List<Payment> payments = paymentRepository.findAllByUserIdAndTenantIdInAndBillingMonthBetweenAndDeletedAtIsNull(
                userId, tenantIds, from, lastBillingMonth.atDay(1));
        return toBillingDataByTenant(tenants, billingPolicies, payments);
    }

    /** 임차인 한 명의 계약 전 기간을 적재한다. */
    public BillingData load(Long userId, Tenant tenant) {
        return loadAll(userId, List.of(tenant)).getOrDefault(tenant.getTenantId(), BillingData.empty());
    }

    /**
     * 정책과 활성 납부를 각 한 번 조회해 월별 목록을 조립한다. 계산용 금액과 함께 원래 납부 금액·날짜·ID를
     * 보존하므로 초과 납부의 청구 반영액이 제한되어도 수정 화면에는 실제 납부 정보를 제공한다.
     */
    public TenantBillingHistoryData loadHistory(Long userId, Tenant tenant) {
        List<Long> tenantIds = List.of(tenant.getTenantId());
        List<TenantBillingPolicy> billingPolicies =
                tenantBillingPolicyRepository.findAllByTenantIdInAndDeletedAtIsNull(tenantIds);
        List<Payment> payments = paymentRepository.findAllByUserIdAndTenantIdInAndDeletedAtIsNull(userId, tenantIds);
        return toHistoryData(tenant, billingPolicies, payments);
    }

    /**
     * 여러 계약의 청구 이력과 납부 원장을 두 번의 조회로 적재한다. 삭제된 계약이 섞이는 수익 집계용이지만
     * 계약 삭제가 청구 정책을 과거 이력으로 보존하므로 활성 정책만 읽으면 되고, 납부는 청구 월 범위로 제한한다.
     */
    public Map<Long, TenantBillingHistoryData> loadHistories(
            Long userId, List<Tenant> tenants, LocalDate from, LocalDate to) {
        if (tenants.isEmpty()) {
            return Map.of();
        }

        List<Long> tenantIds = toTenantIds(tenants);
        List<TenantBillingPolicy> billingPolicies =
                tenantBillingPolicyRepository.findAllByTenantIdInAndDeletedAtIsNull(tenantIds);
        Map<Long, List<TenantBillingPolicy>> policiesByTenant =
                billingPolicies.stream().collect(Collectors.groupingBy(TenantBillingPolicy::getTenantId));
        List<Payment> payments = paymentRepository.findAllByUserIdAndTenantIdInAndBillingMonthBetweenAndDeletedAtIsNull(
                userId, tenantIds, from, to);
        Map<Long, List<Payment>> paymentsByTenant =
                payments.stream().collect(Collectors.groupingBy(Payment::getTenantId));
        Map<Long, TenantBillingHistoryData> histories = new HashMap<>();
        for (Tenant tenant : tenants) {
            histories.put(
                    tenant.getTenantId(),
                    toHistoryData(
                            tenant,
                            policiesByTenant.getOrDefault(tenant.getTenantId(), List.of()),
                            paymentsByTenant.getOrDefault(tenant.getTenantId(), List.of())));
        }
        return Map.copyOf(histories);
    }

    /** bulk 조회한 알림·요약 입력을 추가 쿼리 없이 공통 계산 엔진 입력으로 변환한다. */
    public PaymentAccountSnapshot toPaymentAccount(Tenant tenant, BillingData billingData) {
        List<EffectiveBillingTerms> effectiveTerms = new ArrayList<>();
        effectiveTerms.add(legacyTerms(tenant));
        billingData.billingPolicies().stream()
                .map(TenantBillingPolicy::toEffectiveBillingTerms)
                .forEach(effectiveTerms::add);
        Map<YearMonth, RecordedPaymentSnapshot> payments = billingData.paidAmounts().entrySet().stream()
                .collect(Collectors.toMap(
                        Map.Entry::getKey,
                        entry -> new RecordedPaymentSnapshot(null, entry.getKey(), entry.getValue(), 0L, 0L)));
        return new PaymentAccountSnapshot(tenant.toBillingContractPeriod(), effectiveTerms, payments);
    }

    /** 계약 기본 조건과 변경 이력, 월별 납부 응답을 계산용 스냅샷으로 묶어 청구 이력 조회가 DB를 반복 조회하지 않게 한다. */
    private TenantBillingHistoryData toHistoryData(
            Tenant tenant, List<TenantBillingPolicy> policies, List<Payment> payments) {
        List<EffectiveBillingTerms> effectiveTerms = new ArrayList<>();
        effectiveTerms.add(legacyTerms(tenant));
        policies.stream().map(TenantBillingPolicy::toEffectiveBillingTerms).forEach(effectiveTerms::add);
        Map<YearMonth, PaymentResponse> paymentResponses = payments.stream()
                .map(PaymentResponseMapper::toPaymentResponse)
                .collect(Collectors.toMap(
                        PaymentResponse::billingMonth, Function.identity(), (first, second) -> second));
        Map<YearMonth, RecordedPaymentSnapshot> snapshots = paymentResponses.values().stream()
                .map(payment -> new RecordedPaymentSnapshot(
                        payment.paymentId(),
                        payment.billingMonth(),
                        payment.amount(),
                        payment.rentAmount(),
                        payment.maintenanceAmount()))
                .collect(Collectors.toMap(RecordedPaymentSnapshot::billingMonth, Function.identity()));
        PaymentAccountSnapshot account =
                new PaymentAccountSnapshot(tenant.toBillingContractPeriod(), effectiveTerms, snapshots);
        return new TenantBillingHistoryData(account, paymentResponses);
    }

    /** 정책 이력이 시작되기 전 구간에는 임차인에 저장된 legacy 청구값이 계약 시작월부터 적용된다. */
    private EffectiveBillingTerms legacyTerms(Tenant tenant) {
        return new EffectiveBillingTerms(
                null,
                tenant.getStartDate().withDayOfMonth(1),
                new BillingTerms(
                        tenant.getRentPrice(),
                        tenant.getMaintenanceFee(),
                        tenant.getPaymentDay(),
                        tenant.getBillingTiming(),
                        tenant.getRentBillingCycle()));
    }

    /** 이미 조회한 임차인 목록에서 일괄 청구·납부 조회에 필요한 ID만 추출한다. */
    private List<Long> toTenantIds(List<Tenant> tenants) {
        return tenants.stream().map(Tenant::getTenantId).toList();
    }

    /** 일괄 조회한 정책과 납부 금액을 임차인별·귀속월별로 묶는다. 이력이 없는 임차인도 빈 계산 자료로 포함한다. */
    private Map<Long, BillingData> toBillingDataByTenant(
            List<Tenant> tenants, List<TenantBillingPolicy> billingPolicies, List<Payment> payments) {
        Map<Long, List<TenantBillingPolicy>> policiesByTenant = new HashMap<>();
        billingPolicies.forEach(policy -> policiesByTenant
                .computeIfAbsent(policy.getTenantId(), ignored -> new ArrayList<>())
                .add(policy));

        Map<Long, Map<YearMonth, Long>> paidAmountsByTenant = new HashMap<>();
        payments.forEach(payment -> paidAmountsByTenant
                .computeIfAbsent(payment.getTenantId(), ignored -> new HashMap<>())
                .merge(YearMonth.from(payment.getBillingMonth()), payment.getAmount(), Long::sum));

        Map<Long, BillingData> billingDataByTenant = new HashMap<>();
        tenants.forEach(tenant -> billingDataByTenant.put(
                tenant.getTenantId(),
                new BillingData(
                        policiesByTenant.getOrDefault(tenant.getTenantId(), List.of()),
                        paidAmountsByTenant.getOrDefault(tenant.getTenantId(), Map.of()))));
        return billingDataByTenant;
    }
}
