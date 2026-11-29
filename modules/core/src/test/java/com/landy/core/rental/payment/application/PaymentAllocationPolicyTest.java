package com.landy.core.rental.payment.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.LocalDate;
import java.time.YearMonth;

import org.junit.jupiter.api.Test;

import com.landy.core.fixture.TenantFixture;
import com.landy.core.rental.payment.implementation.PaymentAllocationPolicy;
import com.landy.core.rental.payment.implementation.PaymentAllocationPolicy.Allocation;
import com.landy.core.rental.tenant.domain.entity.Tenant;
import com.landy.core.rental.tenant.domain.entity.TenantBillingPolicy;
import com.landy.core.rental.tenant.domain.type.BillingCycle;
import com.landy.usecases.global.exception.BusinessException;
import com.landy.usecases.global.exception.ErrorCode;

class PaymentAllocationPolicyTest {

    private final PaymentAllocationPolicy policy = new PaymentAllocationPolicy();

    @Test
    void statedAllocationPassesThrough() {
        Allocation allocation = policy.resolve(
                tenant(100_000L, BillingCycle.MONTHLY),
                billingPolicy(100_000L, BillingCycle.MONTHLY),
                YearMonth.of(2026, 6),
                300_000L,
                300_000L,
                0L);

        assertThat(allocation.rentAmount()).isEqualTo(300_000L);
        assertThat(allocation.maintenanceAmount()).isZero();
    }

    @Test
    void omittedAllocationPaysMaintenanceFirst() {
        Allocation allocation = policy.resolve(
                tenant(100_000L, BillingCycle.MONTHLY),
                billingPolicy(100_000L, BillingCycle.MONTHLY),
                YearMonth.of(2026, 6),
                300_000L,
                null,
                null);

        assertThat(allocation.rentAmount()).isEqualTo(200_000L);
        assertThat(allocation.maintenanceAmount()).isEqualTo(100_000L);
    }

    @Test
    void rentOnlyMonthAllocatesTheWholePaymentToRent() {
        Allocation allocation = policy.resolve(
                tenant(0L, BillingCycle.MONTHLY),
                billingPolicy(0L, BillingCycle.MONTHLY),
                YearMonth.of(2026, 6),
                300_000L,
                null,
                null);

        assertThat(allocation.rentAmount()).isEqualTo(300_000L);
        assertThat(allocation.maintenanceAmount()).isZero();
    }

    @Test
    void maintenanceOnlyMonthAllocatesTheWholePaymentToMaintenance() {
        Allocation allocation = policy.resolve(
                tenant(100_000L, BillingCycle.ONE_TIME),
                billingPolicy(100_000L, BillingCycle.ONE_TIME),
                YearMonth.of(2026, 6),
                150_000L,
                null,
                null);

        assertThat(allocation.rentAmount()).isZero();
        assertThat(allocation.maintenanceAmount()).isEqualTo(150_000L);
    }

    @Test
    void rejectsSingleSidedAllocation() {
        assertThatThrownBy(() -> policy.resolve(
                        tenant(100_000L, BillingCycle.MONTHLY),
                        billingPolicy(100_000L, BillingCycle.MONTHLY),
                        YearMonth.of(2026, 6),
                        300_000L,
                        300_000L,
                        null))
                .isInstanceOf(BusinessException.class)
                .extracting("errorCode")
                .isEqualTo(ErrorCode.PAYMENT_ALLOCATION_INVALID);
    }

    private Tenant tenant(long maintenanceFee, BillingCycle billingCycle) {
        return TenantFixture.builder()
                .tenantId(10L)
                .rentPrice(500_000L)
                .maintenanceFee(maintenanceFee)
                .paymentDay(5)
                .rentBillingCycle(billingCycle)
                .startDate(LocalDate.of(2026, 3, 1))
                .build();
    }

    private TenantBillingPolicy billingPolicy(long maintenanceFee, BillingCycle billingCycle) {
        return TenantBillingPolicy.builder()
                .tenantId(10L)
                .effectiveFromMonth(LocalDate.of(2026, 3, 1))
                .rentPrice(500_000L)
                .maintenanceFee(maintenanceFee)
                .paymentDay(5)
                .rentBillingCycle(billingCycle)
                .build();
    }
}
