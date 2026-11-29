package com.landy.core.rental.payment.domain.entity;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.LocalDate;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.landy.core.rental.domain.vo.Money;
import com.landy.core.rental.payment.domain.type.PaymentSource;

class PaymentTest {

    private static final long OVER_LIMIT = Money.MAX_WON + 1;

    @Test
    @DisplayName("요청 검증을 우회한 상한 초과 금액은 등록·수정·배분 어느 진입점에서도 반영되지 않는다")
    void rejectsAmountAboveUpperBoundAtEveryEntryPoint() {
        assertThatThrownBy(() -> payment(OVER_LIMIT, 0L, 0L)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> payment(500_000L, OVER_LIMIT, 0L)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> payment(500_000L, 0L, OVER_LIMIT)).isInstanceOf(IllegalArgumentException.class);

        Payment payment = payment(500_000L, 450_000L, 50_000L);
        assertThatThrownBy(() -> payment.update(null, null, OVER_LIMIT, null))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> payment.applyAllocation(OVER_LIMIT, 0L)).isInstanceOf(IllegalArgumentException.class);

        // 거부된 요청은 기존 금액을 건드리지 않는다.
        assertThat(payment.getAmount()).isEqualTo(500_000L);
        assertThat(payment.getRentAmount()).isEqualTo(450_000L);
        assertThat(payment.getMaintenanceAmount()).isEqualTo(50_000L);
    }

    private Payment payment(long amount, long rentAmount, long maintenanceAmount) {
        return Payment.builder()
                .userId(1L)
                .tenantId(10L)
                .billingMonth(LocalDate.of(2026, 9, 1))
                .paidAt(LocalDate.of(2026, 9, 12))
                .amount(amount)
                .rentAmount(rentAmount)
                .maintenanceAmount(maintenanceAmount)
                .paymentSource(PaymentSource.MANUAL)
                .build();
    }
}
