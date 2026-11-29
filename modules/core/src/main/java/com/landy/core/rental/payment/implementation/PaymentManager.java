package com.landy.core.rental.payment.implementation;

import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import lombok.RequiredArgsConstructor;

import com.landy.core.rental.billing.domain.EffectiveBillingTerms;
import com.landy.core.rental.payment.application.calculation.PaymentAccountSnapshot;
import com.landy.core.rental.payment.application.calculation.PaymentDraft;
import com.landy.core.rental.payment.application.calculation.PaymentRuleEngine;
import com.landy.core.rental.payment.application.calculation.PaymentRuleViolationException;
import com.landy.core.rental.payment.application.calculation.RecordedPaymentSnapshot;
import com.landy.core.rental.payment.domain.entity.Payment;
import com.landy.core.rental.payment.domain.event.PaymentRecordedEvent;
import com.landy.core.rental.payment.implementation.PaymentAllocationPolicy.Allocation;
import com.landy.core.rental.payment.infra.persistence.PaymentRepository;
import com.landy.core.rental.tenant.domain.entity.Tenant;
import com.landy.core.rental.tenant.domain.entity.TenantBillingPolicy;
import com.landy.core.rental.tenant.implementation.TenantBillingPolicyManager;
import com.landy.core.rental.tenant.infra.persistence.TenantRepository;
import com.landy.usecases.global.exception.BusinessException;
import com.landy.usecases.global.exception.ErrorCode;
import com.landy.usecases.rental.payment.application.dto.CreatePaymentCommand;
import com.landy.usecases.rental.payment.application.dto.CreatePaymentsCommand;
import com.landy.usecases.rental.payment.application.dto.CreatePaymentsResponse;
import com.landy.usecases.rental.payment.application.dto.PaymentResponse;
import com.landy.usecases.rental.payment.application.dto.PaymentSettlementResponse;
import com.landy.usecases.rental.payment.application.dto.SettleOverduePaymentsCommand;
import com.landy.usecases.rental.payment.application.dto.UpdatePaymentCommand;

/**
 * 임차인·청구 월별 납부 한 건을 관리하고, 일괄 완납 시 미납 회차를 당시 청구 정책 기준으로 보정한다.
 */
@Component
@RequiredArgsConstructor
public class PaymentManager {

    private static final int MAX_INITIAL_PAYMENT_HISTORY_MONTHS = 120;

    private final PaymentRepository paymentRepository;
    private final TenantRepository tenantRepository;
    private final TenantBillingPolicyManager tenantBillingPolicyManager;
    private final PaymentAllocationPolicy paymentAllocationPolicy;
    private final PaymentRuleEngine paymentRuleEngine;
    private final ApplicationEventPublisher applicationEventPublisher;
    private final PaymentWriter paymentWriter;
    private final Clock clock;

    /** 소유권·납부일·귀속월 청구와 중복 여부를 검증하고 납부를 저장한다. 신규 납부 이벤트를 같은 트랜잭션에서 발행해 커밋 후 알림 경로와 연결한다. */
    @Transactional
    public PaymentResponse createPayment(Long userId, CreatePaymentCommand request) {
        Tenant tenant = validateAccessibleTenant(userId, request.tenantId());
        validatePaidAtNotFuture(request.paidAt());
        TenantBillingPolicy billingPolicy =
                tenantBillingPolicyManager.getBillingPolicy(tenant.getTenantId(), request.billingMonth());
        PaymentDraft draft;
        try {
            PaymentAccountSnapshot account = paymentAccount(tenant, List.of(billingPolicy), List.of());
            draft = paymentRuleEngine.createDraft(
                    account,
                    request.billingMonth(),
                    request.paidAt(),
                    request.amount(),
                    request.rentAmount(),
                    request.maintenanceAmount(),
                    PaymentContractMapper.toDomain(request.paymentSource()),
                    LocalDate.now(clock));
        } catch (PaymentRuleViolationException exception) {
            throw translateRuleViolation(exception);
        }
        validateNotDuplicate(tenant.getTenantId(), request.billingMonth().atDay(1));
        Payment payment = toPayment(userId, tenant.getTenantId(), draft);

        Payment savedPayment = paymentWriter.savePayment(payment);
        PaymentRecordedEvent paymentRecordedEvent = PaymentRecordedEvent.from(savedPayment);
        applicationEventPublisher.publishEvent(paymentRecordedEvent);

        return PaymentResponseMapper.toPaymentResponse(savedPayment);
    }

    /** 일괄 납부의 권한·청구·중복을 모두 검증한 뒤 한 트랜잭션으로 저장한다. 오류에는 요청 항목 위치를 붙이고 응답 순서는 요청 순서를 유지한다. */
    @Transactional
    public CreatePaymentsResponse createPayments(Long userId, CreatePaymentsCommand request) {
        validatePaymentBatchRequest(request);
        List<CreatePaymentCommand> paymentRequests = request.payments();
        List<Long> tenantIds = paymentRequests.stream()
                .map(CreatePaymentCommand::tenantId)
                .distinct()
                .toList();
        List<Tenant> requestedTenants = tenantRepository.findAllActiveByTenantIdInForUpdate(tenantIds);
        Map<Long, Tenant> tenantsById =
                requestedTenants.stream().collect(Collectors.toMap(Tenant::getTenantId, tenant -> tenant));

        validateAccessibleTenants(userId, paymentRequests, tenantsById);
        Map<Long, List<YearMonth>> billingMonthsByTenant = paymentRequests.stream()
                .collect(Collectors.groupingBy(
                        CreatePaymentCommand::tenantId,
                        LinkedHashMap::new,
                        Collectors.mapping(CreatePaymentCommand::billingMonth, Collectors.toList())));
        List<Tenant> tenants = tenantIds.stream().map(tenantsById::get).toList();
        Map<Long, Map<YearMonth, TenantBillingPolicy>> billingPolicies =
                tenantBillingPolicyManager.getBillingPolicies(tenants, billingMonthsByTenant);

        List<Payment> payments = new ArrayList<>();
        for (int index = 0; index < paymentRequests.size(); index++) {
            CreatePaymentCommand paymentRequest = paymentRequests.get(index);
            try {
                Tenant tenant = tenantsById.get(paymentRequest.tenantId());
                TenantBillingPolicy billingPolicy = getBillingPolicy(billingPolicies, paymentRequest);
                Payment payment = createPayment(userId, tenant, billingPolicy, paymentRequest);
                payments.add(payment);
            } catch (BusinessException exception) {
                throw indexedBusinessException(index, exception);
            }
        }
        validateUniquePaymentKeys(paymentRequests);
        validateNotDuplicated(payments);

        List<Payment> savedPayments = paymentWriter.saveCreatedPaymentsInStableOrder(payments);
        savedPayments.forEach(payment -> {
            PaymentRecordedEvent paymentRecordedEvent = PaymentRecordedEvent.from(payment);
            applicationEventPublisher.publishEvent(paymentRecordedEvent);
        });

        return new CreatePaymentsResponse(savedPayments.stream()
                .map(PaymentResponseMapper::toPaymentResponse)
                .toList());
    }

    /** 납부일 기준 미정산 회차를 생성하거나 기존 부분 납부를 완납 금액으로 보정한다. 신규 행에만 납부 기록 이벤트를 발행해 기존 이력 보정과 구분한다. */
    @Transactional
    public PaymentSettlementResponse settleOverduePayments(Long userId, SettleOverduePaymentsCommand request) {
        Tenant tenant = validateAccessibleTenant(userId, request.tenantId());
        validatePaidAtNotFuture(request.paidAt());
        YearMonth paidAtMonth = YearMonth.from(request.paidAt());
        YearMonth lastBillingMonth =
                tenant.getEndDate() == null ? paidAtMonth : min(YearMonth.from(tenant.getEndDate()), paidAtMonth);
        List<TenantBillingPolicy> policyHistory = tenantBillingPolicyManager.getBillingPolicyHistory(tenant);
        PaymentAccountSnapshot unsettledAccount = paymentAccount(tenant, policyHistory, List.of());
        List<PaymentDraft> candidates = paymentRuleEngine.settle(unsettledAccount, request.paidAt());
        if (candidates.isEmpty()) {
            return new PaymentSettlementResponse(List.of());
        }
        List<Payment> recordedPayments =
                paymentRepository.findAllByUserIdAndTenantIdInAndBillingMonthBetweenAndDeletedAtIsNull(
                        userId,
                        List.of(tenant.getTenantId()),
                        tenant.getStartDate().withDayOfMonth(1),
                        lastBillingMonth.atDay(1));
        PaymentAccountSnapshot recordedAccount = paymentAccount(tenant, policyHistory, recordedPayments);
        List<PaymentDraft> drafts = paymentRuleEngine.settle(recordedAccount, request.paidAt());
        if (drafts.isEmpty()) {
            return new PaymentSettlementResponse(List.of());
        }
        Map<Long, Payment> existingPayments =
                recordedPayments.stream().collect(Collectors.toMap(Payment::getPaymentId, payment -> payment));
        List<Payment> changedPayments = drafts.stream()
                .map(draft -> applyDraft(userId, tenant.getTenantId(), draft, existingPayments))
                .toList();
        // 기존 미달 납부의 보정에는 신규 납부 알림을 보내지 않도록 INSERT 대상만 따로 기억한다.
        Set<LocalDate> createdBillingMonths = changedPayments.stream()
                .filter(payment -> payment.getPaymentId() == null)
                .map(Payment::getBillingMonth)
                .collect(Collectors.toSet());
        List<Payment> persistedPayments = paymentWriter.savePayments(changedPayments);
        List<Payment> savedPayments = persistedPayments.stream()
                .sorted(Comparator.comparing(Payment::getBillingMonth).reversed())
                .toList();
        savedPayments.stream()
                .filter(payment -> createdBillingMonths.contains(payment.getBillingMonth()))
                .forEach(payment -> {
                    PaymentRecordedEvent paymentRecordedEvent = PaymentRecordedEvent.from(payment);
                    applicationEventPublisher.publishEvent(paymentRecordedEvent);
                });

        return new PaymentSettlementResponse(savedPayments.stream()
                .map(PaymentResponseMapper::toPaymentResponse)
                .toList());
    }

    /** 계약 등록 시 기준일 이전의 납부 이력을 제한된 기간만큼 생성한다. 과거 이력 적재는 신규 납부 확인 이벤트를 발행하지 않는다. */
    @Transactional
    public void createInitialPaymentHistory(Long userId, Long tenantId) {
        Tenant tenant = validateAccessibleTenant(userId, tenantId);
        List<TenantBillingPolicy> policyHistory = tenantBillingPolicyManager.getBillingPolicyHistory(tenant);
        PaymentAccountSnapshot account = paymentAccount(tenant, policyHistory, List.of());
        List<PaymentDraft> initialDrafts =
                paymentRuleEngine.initialHistory(account, LocalDate.now(clock), MAX_INITIAL_PAYMENT_HISTORY_MONTHS);
        List<Payment> initialPayments = initialDrafts.stream()
                .map(draft -> toPayment(userId, tenantId, draft))
                .toList();
        paymentWriter.saveInitialPayments(initialPayments);
    }

    /** 납부 PATCH의 미지정 값을 유지하며 귀속월·금액 변경에 필요한 청구 검증과 배분을 수행한다. 귀속월 변경의 중복 충돌은 즉시 확인한다. */
    @Transactional
    public PaymentResponse updatePayment(Long userId, Long paymentId, UpdatePaymentCommand request) {
        Payment payment = getAccessiblePayment(userId, paymentId);
        LocalDate paidAt = request.paidAt() == null ? payment.getPaidAt() : request.paidAt();

        validatePaidAtNotFuture(paidAt);
        YearMonth billingMonthValue =
                request.billingMonth() == null ? YearMonth.from(payment.getBillingMonth()) : request.billingMonth();
        LocalDate billingMonth = toBillingMonthDate(billingMonthValue);
        boolean billingMonthChanged = !Objects.equals(payment.getBillingMonth(), billingMonth);
        boolean amountChanged = request.amount() != null && !Objects.equals(request.amount(), payment.getAmount());
        boolean allocationProvided = request.rentAmount() != null || request.maintenanceAmount() != null;
        Allocation allocation = null;
        if (billingMonthChanged || amountChanged || allocationProvided) {
            Tenant tenant = billingMonthChanged || allocationProvided
                    ? validateAccessibleTenant(userId, payment.getTenantId())
                    : getTenantForStoredPayment(payment);
            TenantBillingPolicy billingPolicy =
                    tenantBillingPolicyManager.getBillingPolicy(payment.getTenantId(), billingMonthValue);
            if (billingMonthChanged) {
                validateBillableBillingMonth(tenant, billingPolicy, billingMonthValue);
                validateNotDuplicate(payment.getTenantId(), billingMonth);
            }
            long targetAmount = request.amount() != null ? request.amount() : payment.getAmount();
            allocation = paymentAllocationPolicy.resolve(
                    tenant,
                    billingPolicy,
                    billingMonthValue,
                    targetAmount,
                    request.rentAmount(),
                    request.maintenanceAmount());
        }

        payment.update(
                billingMonth,
                request.paidAt(),
                request.amount(),
                PaymentContractMapper.toDomain(request.paymentSource()));
        if (allocation != null) {
            payment.applyAllocation(allocation.rentAmount(), allocation.maintenanceAmount());
        }
        if (billingMonthChanged) {
            // 청구 월 변경 때만 유니크 인덱스 충돌 가능성이 생기므로 즉시 flush해 API 오류로 변환한다.
            paymentWriter.flushPaymentChanges();
        }

        return PaymentResponseMapper.toPaymentResponse(payment);
    }

    /** 소유권이 확인된 납부를 soft delete해 계산 대상에서는 제외하고 이력을 남긴다. */
    @Transactional
    public void deletePayment(Long userId, Long paymentId) {
        Payment payment = getAccessiblePayment(userId, paymentId);
        payment.markDeleted(LocalDateTime.now(clock));
    }

    /** 일괄 납부가 비어 있거나 허용 건수를 넘거나 null 항목을 포함하면 DB 작업 전에 요청을 거부한다. */
    private void validatePaymentBatchRequest(CreatePaymentsCommand request) {
        if (request == null
                || request.payments() == null
                || request.payments().isEmpty()
                || request.payments().size() > CreatePaymentsCommand.MAX_PAYMENT_COUNT
                || request.payments().stream().anyMatch(Objects::isNull)) {
            throw BusinessException.of(ErrorCode.REQUEST_BODY_INVALID);
        }
    }

    /** 활성 납부 기록의 소유권을 검증해 타인의 납부 수정·삭제를 막는다. */
    private Payment getAccessiblePayment(Long userId, Long paymentId) {
        Payment payment = paymentRepository
                .findByPaymentIdAndDeletedAtIsNull(paymentId)
                .orElseThrow(() -> BusinessException.of(ErrorCode.PAYMENT_NOT_FOUND));
        if (!Objects.equals(payment.getUserId(), userId)) {
            throw BusinessException.of(ErrorCode.PAYMENT_FORBIDDEN);
        }
        getTenantForStoredPayment(payment);
        paymentWriter.refreshPayment(payment);
        if (payment.getDeletedAt() != null) {
            throw BusinessException.of(ErrorCode.PAYMENT_NOT_FOUND);
        }
        return payment;
    }

    /** 등록 대상 임차인이 활성 상태이고 현재 사용자 소유인지 확인해 잘못된 계약으로 납부가 기록되지 않게 한다. */
    private Tenant validateAccessibleTenant(Long userId, Long tenantId) {
        Tenant tenant = tenantRepository
                .findActiveByTenantIdForUpdate(tenantId)
                .orElseThrow(() -> BusinessException.of(ErrorCode.TENANT_NOT_FOUND));
        if (!Objects.equals(tenant.getUserId(), userId)) {
            throw BusinessException.of(ErrorCode.TENANT_FORBIDDEN);
        }

        return tenant;
    }

    /** 일괄 조회한 임차인들의 존재·소유권을 요청 순서대로 검증하고 실패한 항목 위치를 오류에 남긴다. */
    private void validateAccessibleTenants(
            Long userId, List<CreatePaymentCommand> requests, Map<Long, Tenant> tenantsById) {
        for (int index = 0; index < requests.size(); index++) {
            Long tenantId = requests.get(index).tenantId();
            Tenant tenant = tenantsById.get(tenantId);
            if (tenant == null) {
                throw BusinessException.of(
                        ErrorCode.TENANT_NOT_FOUND,
                        "payments[%d]: %s".formatted(index, ErrorCode.TENANT_NOT_FOUND.getMessage()));
            }
            if (!Objects.equals(tenant.getUserId(), userId)) {
                throw BusinessException.of(
                        ErrorCode.TENANT_FORBIDDEN,
                        "payments[%d]: %s".formatted(index, ErrorCode.TENANT_FORBIDDEN.getMessage()));
            }
        }
    }

    /** 한 요청 안에서 같은 임차인·귀속월이 중복되지 않도록 검사하고 먼저 나온 항목 위치도 함께 안내한다. */
    private void validateUniquePaymentKeys(List<CreatePaymentCommand> requests) {
        Map<PaymentKey, Integer> firstIndices = new HashMap<>();
        for (int index = 0; index < requests.size(); index++) {
            CreatePaymentCommand request = requests.get(index);
            PaymentKey key =
                    new PaymentKey(request.tenantId(), request.billingMonth().atDay(1));
            Integer firstIndex = firstIndices.putIfAbsent(key, index);
            if (firstIndex != null) {
                throw BusinessException.of(
                        ErrorCode.PAYMENT_DUPLICATED,
                        "payments[%d]: payments[%d]와 동일한 임차인·청구월입니다.".formatted(index, firstIndex));
            }
        }
    }

    /** 일괄 등록에서 이미 조회한 임차인과 청구 조건으로 납부 초안을 만들고 업무 규칙 오류를 API 업무 오류로 변환한다. */
    private Payment createPayment(
            Long userId, Tenant tenant, TenantBillingPolicy billingPolicy, CreatePaymentCommand request) {
        PaymentAccountSnapshot account = new PaymentAccountSnapshot(
                tenant.toBillingContractPeriod(), List.of(billingPolicy.toEffectiveBillingTerms()), Map.of());
        try {
            Long tenantId = tenant.getTenantId();
            PaymentDraft draft = paymentRuleEngine.createDraft(
                    account,
                    request.billingMonth(),
                    request.paidAt(),
                    request.amount(),
                    request.rentAmount(),
                    request.maintenanceAmount(),
                    PaymentContractMapper.toDomain(request.paymentSource()),
                    LocalDate.now(clock));
            return toPayment(userId, tenantId, draft);
        } catch (PaymentRuleViolationException exception) {
            throw translateRuleViolation(exception);
        }
    }

    /** 일괄 조회 결과에서 요청 임차인·귀속월의 청구 정책을 꺼내고 누락된 정책은 명확한 업무 오류로 처리한다. */
    private TenantBillingPolicy getBillingPolicy(
            Map<Long, Map<YearMonth, TenantBillingPolicy>> billingPolicies, CreatePaymentCommand request) {
        return Optional.ofNullable(billingPolicies.get(request.tenantId()))
                .map(policiesByMonth -> policiesByMonth.get(request.billingMonth()))
                .orElseThrow(() -> BusinessException.of(ErrorCode.TENANT_BILLING_POLICY_NOT_FOUND));
    }

    /** 저장된 납부 키를 한 번에 조회해 일괄 요청과 겹치는 임차인·귀속월이 있는지 검사한다. */
    private void validateNotDuplicated(List<Payment> payments) {
        List<Long> tenantIds =
                payments.stream().map(Payment::getTenantId).distinct().toList();
        List<LocalDate> billingMonths =
                payments.stream().map(Payment::getBillingMonth).distinct().toList();
        Set<PaymentKey> existingKeys =
                paymentRepository
                        .findAllByTenantIdInAndBillingMonthInAndDeletedAtIsNull(tenantIds, billingMonths)
                        .stream()
                        .map(payment -> new PaymentKey(payment.getTenantId(), payment.getBillingMonth()))
                        .collect(Collectors.toSet());
        for (int index = 0; index < payments.size(); index++) {
            Payment payment = payments.get(index);
            if (existingKeys.contains(new PaymentKey(payment.getTenantId(), payment.getBillingMonth()))) {
                throw BusinessException.of(
                        ErrorCode.PAYMENT_DUPLICATED,
                        "payments[%d]: %s".formatted(index, ErrorCode.PAYMENT_DUPLICATED.getMessage()));
            }
        }
    }

    /** 개별 납부의 오류 코드와 원인을 유지하면서 일괄 요청의 어느 항목이 실패했는지 덧붙인다. */
    private BusinessException indexedBusinessException(int index, BusinessException exception) {
        return BusinessException.of(
                exception.getErrorCode(), "payments[%d]: %s".formatted(index, exception.getMessage()));
    }

    /** 삭제된 임차인의 보존 납부도 금액만 수정할 수 있도록 soft delete 여부와 무관하게 청구 주체를 복원한다. */
    private Tenant getTenantForStoredPayment(Payment payment) {
        return tenantRepository
                .findByTenantIdForUpdate(payment.getTenantId())
                .orElseThrow(() -> BusinessException.of(ErrorCode.TENANT_NOT_FOUND));
    }

    /** 월 단위 입력을 DB에서 사용하는 매월 1일로 정규화해 귀속월 비교와 중복 판정을 일치시킨다. */
    private LocalDate toBillingMonthDate(YearMonth billingMonth) {
        return YearMonth.from(billingMonth).atDay(1);
    }

    /** 납부일 누락이나 미래 납부 기록을 차단해 아직 발생하지 않은 입금이 정산에 반영되지 않게 한다. */
    private void validatePaidAtNotFuture(LocalDate paidAt) {
        if (paidAt == null || paidAt.isAfter(LocalDate.now(clock))) {
            throw BusinessException.of(ErrorCode.PAYMENT_PAID_AT_IN_FUTURE);
        }
    }

    /** 같은 임차인·귀속월의 활성 납부가 이미 있으면 정상 경로에서 중복 등록을 거부한다. 동시 요청의 최종 차단은 DB 제약이 담당한다. */
    private void validateNotDuplicate(Long tenantId, LocalDate billingMonth) {
        if (paymentRepository.existsByTenantIdAndBillingMonthAndDeletedAtIsNull(tenantId, billingMonth)) {
            throw BusinessException.of(ErrorCode.PAYMENT_DUPLICATED);
        }
    }

    /** 귀속월 이동 시 실제 청구가 있는지 검사한다. 계약 밖인 경우와 계약 중이지만 청구가 없는 경우를 구별해 금액이 계산에서 사라지는 입력을 막는다. */
    private void validateBillableBillingMonth(
            Tenant tenant, TenantBillingPolicy billingPolicy, YearMonth billingMonth) {
        if (!billingPolicy.billableChargeLines(tenant, billingMonth).isEmpty()) {
            return;
        }
        LocalDate billingReferenceDate = billingPolicy.calculateBillingReferenceDate(billingMonth);
        if (tenant.isInContract(billingReferenceDate)) {
            // 계약 중이지만 청구 라인이 없는 달(기간 일시납의 시작월 이후)에 납부가 귀속되면
            // 잔액 계산에서 조용히 증발하므로 입력 시점에 차단한다.
            throw BusinessException.of(ErrorCode.PAYMENT_NOT_BILLABLE);
        }
        throw BusinessException.of(ErrorCode.TENANT_BILLING_MONTH_OUTSIDE_CONTRACT);
    }

    /** 정산 초안을 신규 납부 생성 또는 기존 부분 납부 갱신으로 적용해 같은 회차에 중복 행을 만들지 않는다. */
    private Payment applyDraft(Long userId, Long tenantId, PaymentDraft draft, Map<Long, Payment> existingPayments) {
        if (draft.storedPaymentId() == null) {
            return toPayment(userId, tenantId, draft);
        }
        Payment payment = Optional.ofNullable(existingPayments.get(draft.storedPaymentId()))
                .orElseThrow(() -> BusinessException.of(ErrorCode.PAYMENT_NOT_FOUND));
        payment.update(draft.billingMonth().atDay(1), draft.paidAt(), draft.amount(), draft.paymentSource());
        payment.applyAllocation(draft.rentAmount(), draft.maintenanceAmount());
        return payment;
    }

    /** 검증된 납부 초안에 사용자·임차인 소속을 붙여 저장 엔티티로 변환한다. 귀속월은 DB의 월초 날짜 표현을 사용한다. */
    private Payment toPayment(Long userId, Long tenantId, PaymentDraft draft) {
        return Payment.builder()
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

    /** 순수 납부 규칙의 위반 유형을 서비스에서 사용하는 업무 오류 코드로 옮겨 도메인이 API 오류 체계를 알지 않게 한다. */
    private BusinessException translateRuleViolation(PaymentRuleViolationException exception) {
        return switch (exception.violation()) {
            case BILLING_MONTH_OUTSIDE_CONTRACT ->
                BusinessException.of(ErrorCode.TENANT_BILLING_MONTH_OUTSIDE_CONTRACT);
        };
    }

    /** 계약 기본 조건·청구 이력·기록된 납부를 계산용 스냅샷으로 묶어 순수 규칙 엔진이 저장소를 직접 조회하지 않게 한다. */
    private PaymentAccountSnapshot paymentAccount(
            Tenant tenant, List<TenantBillingPolicy> policies, List<Payment> payments) {
        List<EffectiveBillingTerms> terms = new ArrayList<>();
        terms.add(TenantBillingPolicy.builder()
                .tenantId(tenant.getTenantId())
                .effectiveFromMonth(tenant.getStartDate().withDayOfMonth(1))
                .rentPrice(tenant.getRentPrice())
                .maintenanceFee(tenant.getMaintenanceFee())
                .paymentDay(tenant.getPaymentDay())
                .billingTiming(tenant.getBillingTiming())
                .rentBillingCycle(tenant.getRentBillingCycle())
                .build()
                .toEffectiveBillingTerms());
        policies.stream().map(TenantBillingPolicy::toEffectiveBillingTerms).forEach(terms::add);
        Map<YearMonth, RecordedPaymentSnapshot> recorded = payments.stream()
                .collect(Collectors.toMap(
                        payment -> YearMonth.from(payment.getBillingMonth()),
                        payment -> new RecordedPaymentSnapshot(
                                payment.getPaymentId(),
                                YearMonth.from(payment.getBillingMonth()),
                                payment.getAmount(),
                                payment.getRentAmount(),
                                payment.getMaintenanceAmount()),
                        (first, second) -> second));
        return new PaymentAccountSnapshot(tenant.toBillingContractPeriod(), terms, recorded);
    }

    /** 계약 종료월과 납부월 중 앞선 월을 선택해 정산 범위가 계약이나 기준 납부일을 넘어가지 않게 한다. */
    private YearMonth min(YearMonth first, YearMonth second) {
        return first.isBefore(second) ? first : second;
    }

    private record PaymentKey(Long tenantId, LocalDate billingMonth) {}
}
