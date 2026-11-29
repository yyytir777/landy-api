package com.landy.core.rental.tenant.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import com.landy.core.fixture.PaymentFixture;
import com.landy.core.fixture.TenantFixture;
import com.landy.core.rental.domain.vo.Money;
import com.landy.core.rental.payment.infra.persistence.PaymentRepository;
import com.landy.core.rental.tenant.domain.entity.Tenant;
import com.landy.core.rental.tenant.domain.entity.TenantBillingPolicy;
import com.landy.core.rental.tenant.domain.type.BillingCycle;
import com.landy.core.rental.tenant.implementation.TenantBillingPolicyManager;
import com.landy.core.rental.tenant.infra.persistence.TenantBillingPolicyRepository;
import com.landy.core.rental.tenant.infra.persistence.TenantRepository;
import com.landy.usecases.global.exception.BusinessException;
import com.landy.usecases.global.exception.ErrorCode;

class OneTimeBillingPolicyManagerTest {

    private final TenantBillingPolicyRepository policies = mock(TenantBillingPolicyRepository.class);
    private final PaymentRepository payments = mock(PaymentRepository.class);
    private final TenantRepository tenants = mock(TenantRepository.class);
    private final List<TenantBillingPolicy> history = new ArrayList<>();

    @BeforeEach
    void useTheStoredPolicyTimeline() {
        when(policies.findAllByTenantIdInAndDeletedAtIsNull(List.of(10L)))
                .thenAnswer(invocation ->
                        history.stream().filter(policy -> !policy.isDeleted()).toList());
        when(policies
                        .findFirstByTenantIdAndEffectiveFromMonthLessThanEqualAndDeletedAtIsNullOrderByEffectiveFromMonthDesc(
                                anyLong(), any(LocalDate.class)))
                .thenAnswer(invocation -> history.stream()
                        .filter(policy -> !policy.isDeleted()
                                && !policy.getEffectiveFromMonth().isAfter(invocation.getArgument(1, LocalDate.class)))
                        .max(Comparator.comparing(TenantBillingPolicy::getEffectiveFromMonth)));
        when(policies.findByTenantIdAndEffectiveFromMonthAndDeletedAtIsNull(anyLong(), any(LocalDate.class)))
                .thenAnswer(invocation -> history.stream()
                        .filter(policy -> !policy.isDeleted()
                                && policy.getEffectiveFromMonth().equals(invocation.getArgument(1, LocalDate.class)))
                        .findFirst());
        when(policies.findAllByTenantIdAndEffectiveFromMonthGreaterThanAndDeletedAtIsNullOrderByEffectiveFromMonthAsc(
                        anyLong(), any(LocalDate.class)))
                .thenAnswer(invocation -> history.stream()
                        .filter(policy -> !policy.isDeleted()
                                && policy.getEffectiveFromMonth().isAfter(invocation.getArgument(1, LocalDate.class)))
                        .sorted(Comparator.comparing(TenantBillingPolicy::getEffectiveFromMonth))
                        .toList());
        when(policies.save(any(TenantBillingPolicy.class))).thenAnswer(invocation -> {
            TenantBillingPolicy saved = invocation.getArgument(0);
            if (!history.contains(saved)) {
                history.add(saved);
            }
            return saved;
        });
    }

    @ParameterizedTest
    @CsvSource({"50000,5", "55000,10"})
    void futureTotalCorrectionPreservesReservedMaintenanceAndDueDay(long firstFee, int firstDay) {
        Tenant tenant = tenant("2026-11-20", "2027-07-19", 5);
        TenantBillingPolicy initial = policy("2026-11-01", 50_000L, 5);
        TenantBillingPolicy reserved = policy("2027-01-01", 70_000L, 15);

        YearMonth applied = manager("2026-10-15").updateBillingPolicy(tenant, 9_000_000L, firstFee, firstDay);

        assertThat(applied).isEqualTo(YearMonth.of(2026, 11));
        assertThat(initial.getRentPrice()).isEqualTo(9_000_000L);
        assertThat(initial.getMaintenanceFee()).isEqualTo(firstFee);
        assertThat(initial.getPaymentDay()).isEqualTo(firstDay);
        assertThat(reserved.getRentPrice()).isEqualTo(9_000_000L);
        assertThat(reserved.getMaintenanceFee()).isEqualTo(70_000L);
        assertThat(reserved.getPaymentDay()).isEqualTo(15);
        assertThat(reserved.getEffectiveFromMonth()).isEqualTo(LocalDate.of(2027, 1, 1));
        assertThat(reserved.isDeleted()).isFalse();
    }

    @Test
    void simultaneousRentIncreaseAndMaintenanceReductionValidateOnlyTheFinalInitialCharge() {
        Tenant tenant = TenantFixture.builder()
                .tenantId(10L)
                .rentPrice(Money.MAX_WON - 10L)
                .maintenanceFee(10L)
                .paymentDay(5)
                .rentBillingCycle(BillingCycle.ONE_TIME)
                .startDate(LocalDate.of(2026, 11, 20))
                .endDate(LocalDate.of(2027, 7, 19))
                .build();
        TenantBillingPolicy initial = TenantBillingPolicy.builder()
                .tenantId(10L)
                .effectiveFromMonth(LocalDate.of(2026, 11, 1))
                .rentPrice(Money.MAX_WON - 10L)
                .maintenanceFee(10L)
                .paymentDay(5)
                .rentBillingCycle(BillingCycle.ONE_TIME)
                .build();
        history.add(initial);

        YearMonth applied = manager("2026-10-15").updateBillingPolicy(tenant, Money.MAX_WON, 0L, 5);

        assertThat(applied).isEqualTo(YearMonth.of(2026, 11));
        assertThat(initial.getRentPrice()).isEqualTo(Money.MAX_WON);
        assertThat(initial.getMaintenanceFee()).isZero();
        assertThat(initial.getTotalChargeFor(tenant, applied)).isEqualTo(Money.MAX_WON);
    }

    @Test
    void extendingThePeriodAllowsMonthlyConditionsInTheNewlyIncludedInstallment() {
        Tenant tenant = tenant("2026-03-20", "2026-11-19", 25);
        TenantBillingPolicy initial = policy("2026-03-01", 50_000L, 25);

        YearMonth applied =
                manager("2026-11-21").updateBillingPolicy(tenant, 8_000_000L, 60_000L, 25, LocalDate.of(2027, 1, 19));

        assertThat(applied).isEqualTo(YearMonth.of(2026, 11));
        assertThat(initial.getMaintenanceFee()).isEqualTo(50_000L);
        assertThat(history)
                .filteredOn(policy -> policy.getEffectiveFromMonth().equals(LocalDate.of(2026, 11, 1)))
                .singleElement()
                .satisfies(policy -> {
                    assertThat(policy.getRentPrice()).isEqualTo(8_000_000L);
                    assertThat(policy.getMaintenanceFee()).isEqualTo(60_000L);
                    assertThat(policy.getPaymentDay()).isEqualTo(25);
                });
    }

    @ParameterizedTest
    @CsvSource({"2026-06-15,2026-07-19,2026-06", "2026-06-25,2026-08-19,2026-07"})
    void addingMaintenanceToAZeroFeeContractUsesTheValidInstallmentAndProtectsArrivedDueDates(
            String today, String end, String expectedMonth) {
        Tenant tenant = TenantFixture.builder()
                .tenantId(10L)
                .rentPrice(8_000_000L)
                .maintenanceFee(0L)
                .paymentDay(25)
                .rentBillingCycle(BillingCycle.ONE_TIME)
                .startDate(LocalDate.of(2026, 3, 20))
                .endDate(LocalDate.parse(end))
                .build();
        TenantBillingPolicy initial = policy("2026-03-01", 0L, 25);
        YearMonth expected = YearMonth.parse(expectedMonth);

        YearMonth applied = manager(today).updateBillingPolicy(tenant, 8_000_000L, 50_000L, 25);

        assertThat(applied).isEqualTo(expected);
        assertThat(initial.getMaintenanceFee()).isZero();
        assertThat(initial.getPaymentDay()).isEqualTo(25);
        assertThat(initial.getRentPrice()).isEqualTo(8_000_000L);
        assertThat(history)
                .filteredOn(policy -> policy.getEffectiveFromMonth().equals(expected.atDay(1)))
                .singleElement()
                .satisfies(policy -> {
                    assertThat(policy.getMaintenanceFee()).isEqualTo(50_000L);
                    assertThat(policy.getTotalChargeFor(tenant, expected)).isEqualTo(50_000L);
                });
    }

    @ParameterizedTest
    @CsvSource({"12,20", "20,12"})
    void neitherOldNorChangedDueDateMayHaveArrived(int oldDay, int changedDay) {
        Tenant tenant = tenant("2026-11-01", "2027-10-31", oldDay);
        TenantBillingPolicy initial = policy("2026-11-01", 50_000L, oldDay);

        assertThatThrownBy(() -> manager("2026-11-15").updateBillingPolicy(tenant, 9_000_000L, 50_000L, changedDay))
                .isInstanceOfSatisfying(
                        BusinessException.class,
                        failure -> assertThat(failure.getErrorCode())
                                .isEqualTo(ErrorCode.TENANT_ONE_TIME_RENT_CHANGE_NOT_ALLOWED));

        assertThat(initial.getRentPrice()).isEqualTo(8_000_000L);
        assertThat(initial.getPaymentDay()).isEqualTo(oldDay);
    }

    @Test
    void anAdvancePartialPaymentProtectsTheInitialTotalBeforeItsDueDate() {
        Tenant tenant = tenant("2026-11-20", "2027-07-19", 5);
        TenantBillingPolicy initial = policy("2026-11-01", 50_000L, 5);
        when(payments.findAllByUserIdAndTenantIdAndBillingMonthAndDeletedAtIsNull(1L, 10L, LocalDate.of(2026, 11, 1)))
                .thenReturn(List.of(PaymentFixture.builder()
                        .billingMonth(LocalDate.of(2026, 11, 1))
                        .paidAt(LocalDate.of(2026, 10, 10))
                        .amount(1_000_000L)
                        .build()));

        assertThatThrownBy(() -> manager("2026-10-15").updateBillingPolicy(tenant, 9_000_000L, 50_000L, 5))
                .isInstanceOfSatisfying(
                        BusinessException.class,
                        failure -> assertThat(failure.getErrorCode())
                                .isEqualTo(ErrorCode.TENANT_ONE_TIME_RENT_CHANGE_NOT_ALLOWED));
        assertThat(initial.getRentPrice()).isEqualTo(8_000_000L);
    }

    @ParameterizedTest
    @CsvSource({"2026-06-19,false", "2026-07-19,true"})
    void shorteningCannotErasePastDueOrAdvancePaidMaintenance(String targetEnd, boolean hasAdvancePayment) {
        Tenant tenant = tenant("2026-03-20", "2026-11-19", 25);
        policy("2026-03-01", 50_000L, 25);
        if (hasAdvancePayment) {
            when(payments.findAllByUserIdAndTenantIdInAndDeletedAtIsNull(1L, List.of(10L)))
                    .thenReturn(List.of(PaymentFixture.builder()
                            .billingMonth(LocalDate.of(2026, 7, 1))
                            .paidAt(LocalDate.of(2026, 7, 10))
                            .amount(50_000L)
                            .rentAmount(0L)
                            .maintenanceAmount(50_000L)
                            .build()));
        }

        assertThatThrownBy(() -> manager("2026-07-15").validateContractPeriodChange(tenant, LocalDate.parse(targetEnd)))
                .isInstanceOfSatisfying(
                        BusinessException.class,
                        failure -> assertThat(failure.getErrorCode())
                                .isEqualTo(ErrorCode.TENANT_BILLING_HISTORY_CONFLICT));
        assertThat(tenant.getEndDate()).isEqualTo(LocalDate.of(2026, 11, 19));
    }

    @Test
    void shorteningMayRemoveOnlyUnpaidFutureMaintenance() {
        Tenant tenant = tenant("2026-03-20", "2026-11-19", 25);
        policy("2026-03-01", 50_000L, 25);

        assertThatCode(() -> manager("2026-07-15").validateContractPeriodChange(tenant, LocalDate.of(2026, 8, 19)))
                .doesNotThrowAnyException();
    }

    private TenantBillingPolicyManager manager(String today) {
        ZoneId seoul = ZoneId.of("Asia/Seoul");
        Clock clock = Clock.fixed(LocalDate.parse(today).atStartOfDay(seoul).toInstant(), seoul);
        return new TenantBillingPolicyManager(policies, payments, tenants, clock);
    }

    private Tenant tenant(String start, String end, int day) {
        return TenantFixture.builder()
                .tenantId(10L)
                .rentPrice(8_000_000L)
                .maintenanceFee(50_000L)
                .paymentDay(day)
                .rentBillingCycle(BillingCycle.ONE_TIME)
                .startDate(LocalDate.parse(start))
                .endDate(LocalDate.parse(end))
                .build();
    }

    private TenantBillingPolicy policy(String month, long fee, int day) {
        TenantBillingPolicy policy = TenantBillingPolicy.builder()
                .tenantId(10L)
                .effectiveFromMonth(LocalDate.parse(month))
                .rentPrice(8_000_000L)
                .maintenanceFee(fee)
                .paymentDay(day)
                .rentBillingCycle(BillingCycle.ONE_TIME)
                .build();
        history.add(policy);
        return policy;
    }
}
