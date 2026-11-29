package com.landy.core.rental.payment.implementation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.LocalDate;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.springframework.dao.CannotAcquireLockException;
import org.springframework.dao.DataIntegrityViolationException;

import com.landy.core.fixture.PaymentFixture;
import com.landy.core.global.infra.persistence.ConstraintViolationClassifier;
import com.landy.core.rental.payment.domain.entity.Payment;
import com.landy.core.rental.payment.infra.persistence.PaymentRepository;
import com.landy.usecases.global.exception.BusinessException;
import com.landy.usecases.global.exception.ErrorCode;

class PaymentWriterTest {

    private final PaymentRepository payments = mock(PaymentRepository.class);
    private final ConstraintViolationClassifier constraints = mock(ConstraintViolationClassifier.class);
    private final PaymentWriter writer =
            new PaymentWriter(payments, constraints, mock(jakarta.persistence.EntityManager.class));

    @Test
    void persistsInKeyOrderButReturnsSavedEntitiesInRequestOrder() {
        Payment first = payment(null, 20L, 9);
        Payment second = payment(null, 10L, 9);
        Payment third = payment(null, 10L, 8);
        Payment savedFirst = payment(1L, 20L, 9);
        Payment savedSecond = payment(2L, 10L, 9);
        Payment savedThird = payment(3L, 10L, 8);
        when(payments.saveAllAndFlush(List.of(third, second, first)))
                .thenReturn(List.of(savedThird, savedSecond, savedFirst));

        assertThat(writer.saveCreatedPaymentsInStableOrder(List.of(first, second, third)))
                .containsExactly(savedFirst, savedSecond, savedThird);
        verify(payments).saveAllAndFlush(List.of(third, second, first));
    }

    @Test
    void onlyKnownPaymentUniqueConstraintIsTranslated() {
        DataIntegrityViolationException collision = new DataIntegrityViolationException("duplicate");
        when(payments.saveAllAndFlush(anyList())).thenThrow(collision);
        when(constraints.matches(collision, "ux_payments_tenant_billing_month")).thenReturn(true);

        assertThatThrownBy(() -> writer.savePayments(List.of(payment(null, 10L, 9))))
                .isInstanceOf(BusinessException.class)
                .extracting("errorCode")
                .isEqualTo(ErrorCode.PAYMENT_DUPLICATED);

        when(constraints.matches(collision, "ux_payments_tenant_billing_month")).thenReturn(false);
        assertThatThrownBy(() -> writer.savePayments(List.of(payment(null, 10L, 9))))
                .isSameAs(collision);
    }

    @Test
    void transientLockFailureRemainsRetryableInsteadOfBecomingDuplicate() {
        CannotAcquireLockException failure = new CannotAcquireLockException("lock timeout");
        when(payments.saveAllAndFlush(anyList())).thenThrow(failure);

        assertThatThrownBy(() -> writer.saveCreatedPaymentsInStableOrder(List.of(payment(null, 10L, 9))))
                .isSameAs(failure);
    }

    private Payment payment(Long id, Long tenantId, int month) {
        return PaymentFixture.builder()
                .paymentId(id)
                .tenantId(tenantId)
                .billingMonth(LocalDate.of(2026, month, 1))
                .build();
    }
}
