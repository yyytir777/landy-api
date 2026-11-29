package com.landy.core.rental.tenant.domain.entity;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.LocalDate;
import java.time.YearMonth;

import org.junit.jupiter.api.Test;

import com.landy.core.rental.domain.vo.Money;
import com.landy.core.rental.tenant.domain.type.BillingTiming;
import com.landy.usecases.global.exception.BusinessException;
import com.landy.usecases.global.exception.ErrorCode;

class TenantBillingPolicyTest {

    @Test
    void invalidPolicyUpdatePreservesTheOriginalAmounts() {
        TenantBillingPolicy policy = TenantBillingPolicy.builder()
                .tenantId(10L)
                .effectiveFromMonth(LocalDate.of(2026, 1, 1))
                .rentPrice(500_000L)
                .maintenanceFee(50_000L)
                .paymentDay(25)
                .build();

        assertThatThrownBy(() -> policy.update(Money.MAX_WON, 1L, 10))
                .isInstanceOfSatisfying(
                        BusinessException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.TENANT_BILLING_AMOUNT_INVALID));
        assertThat(policy.getRentPrice()).isEqualTo(500_000L);
        assertThat(policy.getMaintenanceFee()).isEqualTo(50_000L);
        assertThat(policy.getPaymentDay()).isEqualTo(25);
    }

    @Test
    void calculateDueDateClampsPaymentDayToMonthEnd() {
        TenantBillingPolicy policy = TenantBillingPolicy.builder()
                .tenantId(10L)
                .effectiveFromMonth(LocalDate.of(2026, 1, 1))
                .rentPrice(500_000L)
                .maintenanceFee(0L)
                .paymentDay(31)
                .build();

        assertThat(policy.calculateDueDate(YearMonth.of(2026, 2))).isEqualTo(LocalDate.of(2026, 2, 28));
    }

    @Test
    void postpaidDueDateMovesToNextMonthAndClampsAtThatMonthEnd() {
        TenantBillingPolicy policy = TenantBillingPolicy.builder()
                .tenantId(10L)
                .effectiveFromMonth(LocalDate.of(2026, 1, 1))
                .rentPrice(500_000L)
                .maintenanceFee(0L)
                .paymentDay(31)
                .billingTiming(BillingTiming.POSTPAID)
                .build();

        assertThat(policy.calculateDueDate(YearMonth.of(2026, 1))).isEqualTo(LocalDate.of(2026, 2, 28));
        assertThat(policy.calculateDueDate(YearMonth.of(2028, 1))).isEqualTo(LocalDate.of(2028, 2, 29));
        assertThat(policy.calculateDueDate(YearMonth.of(2026, 12))).isEqualTo(LocalDate.of(2027, 1, 31));
    }

    @Test
    void postpaidBillingReferenceDateStaysInsideBillingMonth() {
        TenantBillingPolicy policy = TenantBillingPolicy.builder()
                .tenantId(10L)
                .effectiveFromMonth(LocalDate.of(2026, 1, 1))
                .rentPrice(500_000L)
                .maintenanceFee(0L)
                .paymentDay(31)
                .billingTiming(BillingTiming.POSTPAID)
                .build();

        assertThat(policy.calculateBillingReferenceDate(YearMonth.of(2026, 2))).isEqualTo(LocalDate.of(2026, 2, 28));
        assertThat(policy.calculateDueDate(YearMonth.of(2026, 2))).isEqualTo(LocalDate.of(2026, 3, 31));
    }

    @Test
    void updatingMutableBillingConditionsPreservesBillingTiming() {
        TenantBillingPolicy policy = TenantBillingPolicy.builder()
                .tenantId(10L)
                .effectiveFromMonth(LocalDate.of(2026, 1, 1))
                .rentPrice(500_000L)
                .maintenanceFee(0L)
                .paymentDay(5)
                .billingTiming(BillingTiming.POSTPAID)
                .build();

        policy.update(550_000L, 50_000L, 10);

        assertThat(policy.getRentPrice()).isEqualTo(550_000L);
        assertThat(policy.getMaintenanceFee()).isEqualTo(50_000L);
        assertThat(policy.getPaymentDay()).isEqualTo(10);
        assertThat(policy.getBillingTiming()).isEqualTo(BillingTiming.POSTPAID);
    }
}
