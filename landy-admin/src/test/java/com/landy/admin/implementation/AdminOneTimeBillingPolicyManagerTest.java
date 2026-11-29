package com.landy.admin.implementation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import com.landy.admin.domain.billing.AdminBillingRule;
import com.landy.admin.domain.billing.AdminChargeType;
import com.landy.admin.domain.entity.AdminPayment;
import com.landy.admin.domain.entity.AdminTenant;
import com.landy.admin.domain.entity.AdminTenantBillingPolicy;
import com.landy.admin.domain.type.AdminBillingTiming;
import com.landy.admin.domain.type.AdminRentChargeFrequency;
import com.landy.admin.global.exception.AdminErrorCode;
import com.landy.admin.global.exception.AdminException;
import com.landy.admin.infra.persistence.AdminPaymentRepository;
import com.landy.admin.infra.persistence.AdminTenantBillingPolicyRepository;
import com.landy.admin.infra.persistence.AdminTenantRepository;

class AdminOneTimeBillingPolicyManagerTest {

    private final AdminTenantBillingPolicyRepository policies = mock(AdminTenantBillingPolicyRepository.class);
    private final AdminPaymentRepository payments = mock(AdminPaymentRepository.class);
    private final AdminTenantRepository tenants = mock(AdminTenantRepository.class);
    private final Clock clock = Clock.fixed(Instant.parse("2026-03-01T00:00:00Z"), ZoneOffset.UTC);
    private final AdminTenantBillingPolicyManager manager =
            new AdminTenantBillingPolicyManager(policies, payments, tenants, clock);

    @Test
    void rentCorrectionUpdatesTheOriginalChargeWithoutDeletingScheduledPolicies() {
        AdminTenant tenant = tenant(LocalDate.of(2026, 3, 20), LocalDate.of(2026, 11, 19));
        AdminTenantBillingPolicy initial = policy(tenant.getStartDate(), 8_000_000L, 50_000L, 5);
        when(policies
                        .findFirstByTenantIdAndEffectiveFromMonthLessThanEqualAndDeletedAtIsNullOrderByEffectiveFromMonthDesc(
                                10L, LocalDate.of(2026, 3, 1)))
                .thenReturn(Optional.of(initial));
        AdminTenantBillingPolicy future = policy(LocalDate.of(2026, 6, 1), 8_000_000L, 70_000L, 25);
        when(policies.findAllByTenantIdInAndDeletedAtIsNull(List.of(10L))).thenReturn(List.of(initial, future));
        when(payments.findAllByUserIdAndTenantIdAndBillingMonthAndDeletedAtIsNull(7L, 10L, LocalDate.of(2026, 3, 1)))
                .thenReturn(List.of());
        manager.validateOneTimeChange(tenant, 9_000_000L, 50_000L, 5, tenant.getEndDate());
        manager.updateOneTimeBillingPolicy(tenant, 9_000_000L, 50_000L, 5, tenant.getEndDate());
        assertThat(initial.getRentPrice()).isEqualTo(9_000_000L);
        assertThat(initial.getMaintenanceFee()).isEqualTo(50_000L);
        assertThat(future.getRentPrice()).isEqualTo(9_000_000L);
        assertThat(future.getMaintenanceFee()).isEqualTo(70_000L);
        assertThat(future.getPaymentDay()).isEqualTo(25);
        assertThat(future.getDeletedAt()).isNull();
        verify(policies, never())
                .findAllByTenantIdAndEffectiveFromMonthGreaterThanAndDeletedAtIsNullOrderByEffectiveFromMonthAsc(
                        any(), any());
    }

    @Test
    void initializedPaymentAlsoPreventsRentCorrection() {
        AdminTenant tenant = tenant(LocalDate.of(2026, 3, 20), LocalDate.of(2026, 11, 19));
        AdminTenantBillingPolicy initial = policy(tenant.getStartDate(), 8_000_000L, 50_000L, 5);
        when(policies
                        .findFirstByTenantIdAndEffectiveFromMonthLessThanEqualAndDeletedAtIsNullOrderByEffectiveFromMonthDesc(
                                10L, LocalDate.of(2026, 3, 1)))
                .thenReturn(Optional.of(initial));
        when(payments.findAllByUserIdAndTenantIdAndBillingMonthAndDeletedAtIsNull(7L, 10L, LocalDate.of(2026, 3, 1)))
                .thenReturn(List.of(mock(AdminPayment.class)));
        assertThatThrownBy(() -> manager.validateOneTimeChange(tenant, 9_000_000L, 50_000L, 5, tenant.getEndDate()))
                .isInstanceOf(AdminException.class)
                .extracting("errorCode")
                .isEqualTo(AdminErrorCode.TENANT_ONE_TIME_RENT_CHANGE_NOT_ALLOWED);
        assertThat(initial.getRentPrice()).isEqualTo(8_000_000L);
    }

    @Test
    void shorteningCannotRemoveAnAlreadyRecordedFutureMaintenancePayment() {
        AdminTenant tenant = tenant(LocalDate.of(2026, 3, 20), LocalDate.of(2026, 11, 19));
        AdminTenantBillingPolicy initial = policy(tenant.getStartDate(), 8_000_000L, 50_000L, 5);
        when(policies
                        .findFirstByTenantIdAndEffectiveFromMonthLessThanEqualAndDeletedAtIsNullOrderByEffectiveFromMonthDesc(
                                any(), any()))
                .thenReturn(Optional.of(initial));
        AdminPayment payment = mock(AdminPayment.class);
        when(payment.getBillingMonth()).thenReturn(LocalDate.of(2026, 10, 1));
        when(payments.findAllByTenantIdAndDeletedAtIsNull(10L)).thenReturn(List.of(payment));
        assertThatThrownBy(
                        () -> manager.validateOneTimeChange(tenant, 8_000_000L, 50_000L, 5, LocalDate.of(2026, 9, 19)))
                .isInstanceOf(AdminException.class)
                .extracting("errorCode")
                .isEqualTo(AdminErrorCode.TENANT_BILLING_HISTORY_CONFLICT);
    }

    @Test
    void monthlyMaintenanceMayBeStoppedWithoutCreatingAnotherRentCharge() {
        AdminTenant tenant = tenant(LocalDate.of(2026, 1, 20), LocalDate.of(2026, 11, 19));
        AdminTenantBillingPolicy initial = policy(tenant.getStartDate(), 8_000_000L, 50_000L, 5);
        when(policies
                        .findFirstByTenantIdAndEffectiveFromMonthLessThanEqualAndDeletedAtIsNullOrderByEffectiveFromMonthDesc(
                                any(), any()))
                .thenReturn(Optional.of(initial));
        manager.updateOneTimeBillingPolicy(tenant, 8_000_000L, 0L, 5, tenant.getEndDate());
        org.mockito.ArgumentCaptor<AdminTenantBillingPolicy> changed =
                org.mockito.ArgumentCaptor.forClass(AdminTenantBillingPolicy.class);
        verify(policies).save(changed.capture());
        assertThat(changed.getValue().getEffectiveFromMonth()).isEqualTo(LocalDate.of(2026, 3, 1));
        assertThat(changed.getValue().getMaintenanceFee()).isZero();
    }

    @ParameterizedTest
    @CsvSource({"2026-06-15,2026-07-19,2026-06", "2026-06-25,2026-08-19,2026-07"})
    void addingMaintenanceToAZeroFeeContractUsesTheValidInstallmentAndProtectsArrivedDueDates(
            String today, String end, String expectedMonth) {
        AdminTenant tenant = tenant(LocalDate.of(2026, 3, 20), LocalDate.parse(end));
        tenant.update(null, null, null, 0L, null, 25, null, null);
        AdminTenantBillingPolicy initial = policy(tenant.getStartDate().withDayOfMonth(1), 8_000_000L, 0L, 25);
        when(policies
                        .findFirstByTenantIdAndEffectiveFromMonthLessThanEqualAndDeletedAtIsNullOrderByEffectiveFromMonthDesc(
                                any(), any()))
                .thenReturn(Optional.of(initial));
        AdminTenantBillingPolicyManager juneManager = new AdminTenantBillingPolicyManager(
                policies,
                payments,
                tenants,
                Clock.fixed(LocalDate.parse(today).atStartOfDay(ZoneOffset.UTC).toInstant(), ZoneOffset.UTC));
        YearMonth expected = YearMonth.parse(expectedMonth);

        YearMonth applied =
                juneManager.updateOneTimeBillingPolicy(tenant, 8_000_000L, 50_000L, 25, tenant.getEndDate());

        assertThat(applied).isEqualTo(expected);
        assertThat(initial.getMaintenanceFee()).isZero();
        assertThat(initial.getPaymentDay()).isEqualTo(25);
        assertThat(initial.getRentPrice()).isEqualTo(8_000_000L);
        org.mockito.ArgumentCaptor<AdminTenantBillingPolicy> changed =
                org.mockito.ArgumentCaptor.forClass(AdminTenantBillingPolicy.class);
        verify(policies).save(changed.capture());
        assertThat(changed.getValue().getEffectiveFromMonth()).isEqualTo(expected.atDay(1));
        assertThat(changed.getValue().getMaintenanceFee()).isEqualTo(50_000L);
        assertThat(AdminBillingRule.billableChargeLines(
                        tenant.toBillingContractPeriod(), changed.getValue().toBillingTerms(), expected))
                .singleElement()
                .satisfies(line -> {
                    assertThat(line.chargeType()).isEqualTo(AdminChargeType.MAINTENANCE);
                    assertThat(line.amount()).isEqualTo(50_000L);
                });
    }

    @Test
    void rentOnlyCorrectionUsesInitialDueDateInsteadOfAReservedMonthlyPaymentDay() {
        AdminTenant tenant = tenant(LocalDate.of(2026, 3, 1), LocalDate.of(2026, 11, 30));
        tenant.update(null, null, null, null, null, 1, null, null);
        AdminTenantBillingPolicy initial = policy(tenant.getStartDate(), 8_000_000L, 50_000L, 5);
        when(policies
                        .findFirstByTenantIdAndEffectiveFromMonthLessThanEqualAndDeletedAtIsNullOrderByEffectiveFromMonthDesc(
                                10L, LocalDate.of(2026, 3, 1)))
                .thenReturn(Optional.of(initial));
        AdminTenantBillingPolicyManager marchFourth = new AdminTenantBillingPolicyManager(
                policies, payments, tenants, Clock.fixed(Instant.parse("2026-03-04T00:00:00Z"), ZoneOffset.UTC));
        marchFourth.validateOneTimeChange(tenant, 9_000_000L, 50_000L, 1, tenant.getEndDate());
        marchFourth.updateOneTimeBillingPolicy(tenant, 9_000_000L, 50_000L, 1, tenant.getEndDate());
        assertThat(initial.getRentPrice()).isEqualTo(9_000_000L);
        assertThat(initial.getPaymentDay()).isEqualTo(5);
    }

    @Test
    void rentAndMaintenanceCorrectionValidatesTheFinalAmountsTogether() {
        long maximum = 100_000_000_000L;
        AdminTenant tenant = tenant(LocalDate.of(2026, 3, 20), LocalDate.of(2026, 11, 19));
        tenant.update(null, null, maximum - 10L, 10L, null, null, null, null);
        AdminTenantBillingPolicy initial = policy(tenant.getStartDate(), maximum - 10L, 10L, 5);
        when(policies
                        .findFirstByTenantIdAndEffectiveFromMonthLessThanEqualAndDeletedAtIsNullOrderByEffectiveFromMonthDesc(
                                10L, LocalDate.of(2026, 3, 1)))
                .thenReturn(Optional.of(initial));
        when(policies.findAllByTenantIdInAndDeletedAtIsNull(List.of(10L))).thenReturn(List.of(initial));
        manager.validateOneTimeChange(tenant, maximum, 0L, 5, tenant.getEndDate());
        manager.updateOneTimeBillingPolicy(tenant, maximum, 0L, 5, tenant.getEndDate());
        assertThat(initial.getRentPrice()).isEqualTo(maximum);
        assertThat(initial.getMaintenanceFee()).isZero();
    }

    private static AdminTenant tenant(LocalDate start, LocalDate end) {
        AdminTenant tenant = AdminTenant.builder()
                .userId(7L)
                .propertyId(8L)
                .roomId(9L)
                .name("계약자")
                .phone("010-1234-5678")
                .rentPrice(8_000_000L)
                .maintenanceFee(50_000L)
                .paymentDay(5)
                .billingTiming(AdminBillingTiming.PREPAID)
                .rentChargeFrequency(AdminRentChargeFrequency.ONE_TIME)
                .startDate(start)
                .endDate(end)
                .build();
        org.springframework.test.util.ReflectionTestUtils.setField(tenant, "tenantId", 10L);
        return tenant;
    }

    private static AdminTenantBillingPolicy policy(LocalDate start, Long rent, Long maintenance, Integer day) {
        return AdminTenantBillingPolicy.builder()
                .tenantId(null)
                .effectiveFromMonth(start)
                .rentPrice(rent)
                .maintenanceFee(maintenance)
                .paymentDay(day)
                .billingTiming(AdminBillingTiming.PREPAID)
                .rentChargeFrequency(AdminRentChargeFrequency.ONE_TIME)
                .build();
    }
}
