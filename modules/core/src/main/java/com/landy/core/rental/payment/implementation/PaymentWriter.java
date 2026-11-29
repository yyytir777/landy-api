package com.landy.core.rental.payment.implementation;

import java.time.LocalDate;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import jakarta.persistence.EntityManager;

import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Component;

import lombok.RequiredArgsConstructor;

import com.landy.core.global.infra.persistence.ConstraintViolationClassifier;
import com.landy.core.rental.payment.domain.entity.Payment;
import com.landy.core.rental.payment.infra.persistence.PaymentRepository;
import com.landy.usecases.global.exception.BusinessException;
import com.landy.usecases.global.exception.ErrorCode;

/** 납부 저장 순서와 유니크 충돌 번역을 통일한다. 호출한 업무의 트랜잭션 안에서 flush까지 수행한다. */
@Component
@RequiredArgsConstructor
public class PaymentWriter {

    private static final String PAYMENT_DEDUP_INDEX_NAME = "ux_payments_tenant_billing_month";
    private final PaymentRepository paymentRepository;
    private final ConstraintViolationClassifier constraintViolationClassifier;
    private final EntityManager entityManager;

    /** 계약 잠금을 기다리는 동안 다른 납부 쓰기가 완료됐을 수 있으므로 최신 원장을 다시 읽는다. */
    public void refreshPayment(Payment payment) {
        entityManager.refresh(payment);
    }

    /** 단일 납부를 즉시 flush해 동시 등록으로 발생한 중복 제약 위반도 같은 업무 오류로 반환한다. */
    public Payment savePayment(Payment payment) {
        try {
            // 사전 중복 조회 이후 들어온 동시 요청은 유니크 인덱스가 최종 차단한다.
            return paymentRepository.saveAndFlush(payment);
        } catch (DataIntegrityViolationException e) {
            throw toPaymentDuplicateOrRethrow(e);
        }
    }

    /** 동시 일괄 저장의 잠금 획득 순서를 일정하게 하려고 임차인·귀속월 순으로 저장한 뒤 호출자에게는 원래 요청 순서로 돌려준다. */
    public List<Payment> saveCreatedPaymentsInStableOrder(List<Payment> payments) {
        List<Payment> sortedPayments = payments.stream()
                .sorted(Comparator.comparing(Payment::getTenantId).thenComparing(Payment::getBillingMonth))
                .toList();
        List<Payment> savedPayments = saveCreatedPayments(sortedPayments);
        Map<PaymentKey, Payment> savedPaymentsByKey = savedPayments.stream()
                .collect(Collectors.toMap(
                        payment -> new PaymentKey(payment.getTenantId(), payment.getBillingMonth()),
                        payment -> payment));
        return payments.stream()
                .map(payment ->
                        savedPaymentsByKey.get(new PaymentKey(payment.getTenantId(), payment.getBillingMonth())))
                .toList();
    }

    /** 신규 납부 묶음을 flush하고 납부 중복 제약만 업무 오류로 변환한다. 잠금·기타 무결성 오류는 원래 원인을 보존한다. */
    private List<Payment> saveCreatedPayments(List<Payment> payments) {
        try {
            return paymentRepository.saveAllAndFlush(payments);
        } catch (DataIntegrityViolationException exception) {
            // 데드락·락 타임아웃(ConcurrencyFailureException)은 재시도 가능한 일시 장애이므로
            // 중복으로 변환하지 않고 전파한다. 전역 핸들러가 503으로 응답한다.
            throw toPaymentDuplicateOrRethrow(exception);
        }
    }

    /** 최초 계약 등록의 과거 납부 이력을 함께 적재하고 중복 오류를 일관되게 변환한다. 생성할 이력이 없으면 저장하지 않는다. */
    public void saveInitialPayments(List<Payment> payments) {
        if (payments.isEmpty()) {
            return;
        }
        try {
            paymentRepository.saveAllAndFlush(payments);
        } catch (DataIntegrityViolationException e) {
            throw toPaymentDuplicateOrRethrow(e);
        }
    }

    /** 정산으로 생성·보정된 납부들을 함께 저장하고 중복 제약 위반을 공통 업무 오류로 변환한다. */
    public List<Payment> savePayments(List<Payment> payments) {
        if (payments.isEmpty()) {
            return List.of();
        }
        try {
            return paymentRepository.saveAllAndFlush(payments);
        } catch (DataIntegrityViolationException e) {
            throw toPaymentDuplicateOrRethrow(e);
        }
    }

    /** 귀속월 변경처럼 중복 충돌이 가능한 변경을 즉시 DB에 반영해 트랜잭션 종료 전에 오류를 해석할 수 있게 한다. */
    public void flushPaymentChanges() {
        try {
            paymentRepository.flush();
        } catch (DataIntegrityViolationException e) {
            throw toPaymentDuplicateOrRethrow(e);
        }
    }

    /** 납부 중복 인덱스 위반만 중복 업무 오류로 바꿔 관련 없는 데이터 무결성 장애가 중복으로 오인되지 않게 한다. */
    private RuntimeException toPaymentDuplicateOrRethrow(DataIntegrityViolationException e) {
        if (constraintViolationClassifier.matches(e, PAYMENT_DEDUP_INDEX_NAME)) {
            return BusinessException.of(ErrorCode.PAYMENT_DUPLICATED);
        }
        return e;
    }

    private record PaymentKey(Long tenantId, LocalDate billingMonth) {}
}
