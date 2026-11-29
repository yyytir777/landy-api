package com.landy.core.rental.tenant.domain.entity;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.LocalDate;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.landy.core.fixture.TenantFixture;
import com.landy.core.rental.tenant.domain.type.BillingCycle;
import com.landy.core.rental.tenant.domain.type.BillingTiming;
import com.landy.usecases.global.exception.BusinessException;
import com.landy.usecases.global.exception.ErrorCode;

class TenantTest {

    @Test
    @DisplayName("연 주기 청구는 후불과 조합할 수 없다")
    void yearlyPostpaidCombinationRejectedAtCreation() {
        assertThatThrownBy(() -> Tenant.builder()
                        .userId(1L)
                        .propertyId(1L)
                        .roomId(1L)
                        .name("홍길동")
                        .phone("010-1234-5678")
                        .rentPrice(10_000_000L)
                        .depositAmount(0L)
                        .paymentDay(5)
                        .billingTiming(BillingTiming.POSTPAID)
                        .rentBillingCycle(BillingCycle.ONE_TIME)
                        .startDate(LocalDate.of(2026, 3, 1))
                        .endDate(LocalDate.of(2027, 2, 28))
                        .build())
                .isInstanceOf(BusinessException.class)
                .extracting("errorCode")
                .isEqualTo(ErrorCode.TENANT_BILLING_CYCLE_TIMING_INVALID);
    }

    @Test
    @DisplayName("연 주기 계약의 시작일은 수정할 수 없다")
    void yearlyContractStartDateIsImmutable() {
        Tenant tenant = TenantFixture.builder()
                .tenantId(10L)
                .rentBillingCycle(BillingCycle.ONE_TIME)
                .startDate(LocalDate.of(2026, 3, 1))
                .build();

        assertThatThrownBy(() ->
                        tenant.update(null, null, null, null, null, null, LocalDate.of(2026, 4, 1), null, false, null))
                .isInstanceOf(BusinessException.class)
                .extracting("errorCode")
                .isEqualTo(ErrorCode.TENANT_ONE_TIME_START_DATE_IMMUTABLE);
    }

    @Test
    @DisplayName("연 주기 계약도 시작일을 보내지 않거나 같은 값이면 수정이 허용된다")
    void yearlyContractAllowsUpdatesWithoutStartDateChange() {
        Tenant tenant = TenantFixture.builder()
                .tenantId(10L)
                .rentBillingCycle(BillingCycle.ONE_TIME)
                .startDate(LocalDate.of(2026, 3, 1))
                .build();

        assertThatCode(() -> tenant.update("김랜디", null, null, null, null, null, null, null, false, null))
                .doesNotThrowAnyException();
        assertThatCode(() ->
                        tenant.update(null, null, null, null, null, null, LocalDate.of(2026, 3, 1), null, false, null))
                .doesNotThrowAnyException();
    }

    @Test
    @DisplayName("일시납은 종료일 없이 생성하거나 기존 종료일을 삭제할 수 없다")
    void oneTimeContractRequiresItsEndDateAtCreationAndUpdate() {
        assertThatThrownBy(() -> TenantFixture.builder()
                        .rentBillingCycle(BillingCycle.ONE_TIME)
                        .endDate(null)
                        .build())
                .isInstanceOf(BusinessException.class)
                .extracting("errorCode")
                .isEqualTo(ErrorCode.TENANT_ONE_TIME_END_DATE_REQUIRED);
        Tenant tenant =
                TenantFixture.builder().rentBillingCycle(BillingCycle.ONE_TIME).build();
        assertThatThrownBy(() -> tenant.update(null, null, null, null, null, null, null, null, true, null))
                .isInstanceOf(BusinessException.class)
                .extracting("errorCode")
                .isEqualTo(ErrorCode.TENANT_ONE_TIME_END_DATE_REQUIRED);
    }

    @Test
    @DisplayName("월 주기 계약의 시작일 수정은 기존대로 허용된다")
    void monthlyContractStartDateRemainsMutable() {
        Tenant tenant = TenantFixture.builder()
                .tenantId(10L)
                .startDate(LocalDate.of(2026, 3, 1))
                .build();

        assertThatCode(() ->
                        tenant.update(null, null, null, null, null, null, LocalDate.of(2026, 4, 1), null, false, null))
                .doesNotThrowAnyException();
    }
}
