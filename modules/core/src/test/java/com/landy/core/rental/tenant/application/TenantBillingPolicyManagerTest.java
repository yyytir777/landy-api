package com.landy.core.rental.tenant.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockito.ArgumentCaptor;
import org.mockito.Captor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

import com.landy.core.fixture.PaymentFixture;
import com.landy.core.fixture.TenantFixture;
import com.landy.core.rental.domain.vo.Money;
import com.landy.core.rental.payment.infra.persistence.PaymentRepository;
import com.landy.core.rental.tenant.domain.entity.Tenant;
import com.landy.core.rental.tenant.domain.entity.TenantBillingPolicy;
import com.landy.core.rental.tenant.domain.type.BillingTiming;
import com.landy.core.rental.tenant.implementation.TenantBillingPolicyManager;
import com.landy.core.rental.tenant.infra.persistence.TenantBillingPolicyRepository;
import com.landy.core.rental.tenant.infra.persistence.TenantRepository;
import com.landy.usecases.global.exception.BusinessException;
import com.landy.usecases.global.exception.ErrorCode;

@ExtendWith(MockitoExtension.class)
class TenantBillingPolicyManagerTest {

    private static final ZoneId SEOUL = ZoneId.of("Asia/Seoul");
    private static final Clock JULY_TENTH = Clock.fixed(Instant.parse("2026-07-10T03:00:00Z"), SEOUL);

    @Mock
    private TenantBillingPolicyRepository billingPolicyRepository;

    @Mock
    private PaymentRepository paymentRepository;

    @Mock
    private TenantRepository tenantRepository;

    @Captor
    private ArgumentCaptor<TenantBillingPolicy> billingPolicyCaptor;

    @Test
    void rejectsAnUnpayablePolicyBeforeReplacingHistory() {
        assertThatThrownBy(() -> createBillingPolicyManager().updateBillingPolicy(tenant(), Money.MAX_WON, 1L, 25))
                .isInstanceOfSatisfying(
                        BusinessException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.TENANT_BILLING_AMOUNT_INVALID));
        verifyNoInteractions(billingPolicyRepository, paymentRepository, tenantRepository);
    }

    @Test
    void legacyFallbackReadsStoredAmountsWithoutApplyingTheNewWriteLimit() {
        Tenant legacy = tenant();
        ReflectionTestUtils.setField(legacy, "rentPrice", Money.MAX_WON + 1L);
        given(tenantRepository.findByTenantIdAndDeletedAtIsNull(10L)).willReturn(Optional.of(legacy));

        TenantBillingPolicy policy = createBillingPolicyManager().getBillingPolicy(10L, YearMonth.of(2026, 7));

        assertThat(policy.getRentPrice()).isEqualTo(Money.MAX_WON + 1L);
    }

    @Test
    void createInitialPolicyCopiesTenantBillingConditionsAndDefaultsMaintenanceFeeToZero() {
        Tenant tenant = TenantFixture.builder()
                .tenantId(10L)
                .rentPrice(500_000L)
                .paymentDay(15)
                .billingTiming(BillingTiming.POSTPAID)
                .startDate(LocalDate.of(2026, 6, 22))
                .build();
        given(billingPolicyRepository.save(any(TenantBillingPolicy.class)))
                .willAnswer(invocation -> invocation.getArgument(0));

        createBillingPolicyManager().createInitialPolicy(tenant);

        verify(billingPolicyRepository).save(billingPolicyCaptor.capture());
        TenantBillingPolicy saved = billingPolicyCaptor.getValue();
        assertThat(saved.getTenantId()).isEqualTo(10L);
        assertThat(saved.getEffectiveFromMonth()).isEqualTo(LocalDate.of(2026, 6, 1));
        assertThat(saved.getRentPrice()).isEqualTo(500_000L);
        assertThat(saved.getMaintenanceFee()).isZero();
        assertThat(saved.getPaymentDay()).isEqualTo(15);
        assertThat(saved.getBillingTiming()).isEqualTo(BillingTiming.POSTPAID);
    }

    /** 현재 월에 납부가 하나라도 있으면(부분·완납·낮춘 청구액 초과 모두) 저장된 배분을 보존하도록 다음 달부터 적용한다. */
    @ParameterizedTest(name = "{0}")
    @CsvSource({
        "부분 납부,                 300000, 500000, 50000",
        "완납,                      500000, 500000, 50000",
        "낮춘 월세보다 많은 기납부, 300000, 200000, 0"
    })
    void updateUsesNextMonthWhenCurrentMonthHasAnyPayment(
            String scenario, long paidAmount, long newRent, long newMaintenance) {
        TenantBillingPolicyManager tenantBillingPolicyManager =
                billingPolicyManagerWithCurrentPolicy(policy(500_000L, 0L, 25, LocalDate.of(2026, 7, 1)));
        given(paymentRepository.findAllByUserIdAndTenantIdAndBillingMonthAndDeletedAtIsNull(
                        1L, 10L, LocalDate.of(2026, 7, 1)))
                .willReturn(List.of(PaymentFixture.builder()
                        .tenantId(10L)
                        .userId(1L)
                        .billingMonth(LocalDate.of(2026, 7, 1))
                        .amount(paidAmount)
                        .build()));
        givenSaveReturnsArgument();

        YearMonth effectiveMonth =
                tenantBillingPolicyManager.updateBillingPolicy(tenant(), newRent, newMaintenance, 25);

        assertThat(effectiveMonth).isEqualTo(YearMonth.of(2026, 8));
        verify(billingPolicyRepository).save(billingPolicyCaptor.capture());
        assertThat(billingPolicyCaptor.getValue()).satisfies(saved -> {
            assertThat(saved.getEffectiveFromMonth()).isEqualTo(LocalDate.of(2026, 8, 1));
            assertThat(saved.getRentPrice()).isEqualTo(newRent);
            assertThat(saved.getMaintenanceFee()).isEqualTo(newMaintenance);
            assertThat(saved.getPaymentDay()).isEqualTo(25);
            assertThat(saved.getBillingTiming()).isEqualTo(BillingTiming.PREPAID);
        });
    }

    @Test
    void updateUsesNextMonthWhenExistingPaymentDayIsToday() {
        TenantBillingPolicyManager tenantBillingPolicyManager =
                billingPolicyManagerWithCurrentPolicy(policy(500_000L, 0L, 10, LocalDate.of(2026, 7, 1)));
        givenNoCurrentMonthPayments();
        givenSaveReturnsArgument();

        YearMonth effectiveMonth = tenantBillingPolicyManager.updateBillingPolicy(tenant(), 500_000L, 0L, 25);

        assertThat(effectiveMonth).isEqualTo(YearMonth.of(2026, 8));
    }

    @Test
    void updateUsesNextMonthWhenChangedPaymentDayIsToday() {
        TenantBillingPolicyManager tenantBillingPolicyManager =
                billingPolicyManagerWithCurrentPolicy(policy(500_000L, 0L, 25, LocalDate.of(2026, 7, 1)));
        givenNoCurrentMonthPayments();
        givenSaveReturnsArgument();

        YearMonth effectiveMonth = tenantBillingPolicyManager.updateBillingPolicy(tenant(), 500_000L, 0L, 10);

        assertThat(effectiveMonth).isEqualTo(YearMonth.of(2026, 8));
    }

    @Test
    void updateUsesNextMonthWhenMonthEndClampedExistingPaymentDayIsToday() {
        Clock februaryMonthEnd = Clock.fixed(Instant.parse("2026-02-28T03:00:00Z"), SEOUL);
        TenantBillingPolicyManager tenantBillingPolicyManager = spy(createBillingPolicyManager(februaryMonthEnd));
        doReturn(policy(500_000L, 0L, 31, LocalDate.of(2026, 2, 1)))
                .when(tenantBillingPolicyManager)
                .getBillingPolicy(10L, YearMonth.of(2026, 2));
        given(paymentRepository.findAllByUserIdAndTenantIdAndBillingMonthAndDeletedAtIsNull(
                        1L, 10L, LocalDate.of(2026, 2, 1)))
                .willReturn(List.of());
        givenSaveReturnsArgument();

        YearMonth effectiveMonth = tenantBillingPolicyManager.updateBillingPolicy(tenant(), 500_000L, 0L, 31);

        assertThat(effectiveMonth).isEqualTo(YearMonth.of(2026, 3));
    }

    @Test
    void updateUsesNextMonthWhenCurrentTermDueDateIsOutsideContract() {
        Tenant tenant = TenantFixture.builder()
                .tenantId(10L)
                .userId(1L)
                .rentPrice(500_000L)
                .paymentDay(15)
                .startDate(LocalDate.of(2026, 7, 20))
                .build();
        TenantBillingPolicyManager tenantBillingPolicyManager =
                billingPolicyManagerWithCurrentPolicy(policy(500_000L, 0L, 15, LocalDate.of(2026, 7, 1)));
        givenNoCurrentMonthPayments();
        givenSaveReturnsArgument();

        YearMonth effectiveMonth = tenantBillingPolicyManager.updateBillingPolicy(tenant, 500_000L, 0L, 25);

        assertThat(effectiveMonth).isEqualTo(YearMonth.of(2026, 8));
    }

    @Test
    void postpaidCurrentMonthUsesBillingReferenceDateForContractBoundary() {
        Tenant tenant = TenantFixture.builder()
                .tenantId(10L)
                .userId(1L)
                .paymentDay(25)
                .billingTiming(BillingTiming.POSTPAID)
                .startDate(LocalDate.of(2026, 1, 1))
                .endDate(LocalDate.of(2026, 7, 31))
                .build();
        TenantBillingPolicyManager tenantBillingPolicyManager = billingPolicyManagerWithCurrentPolicy(
                policy(500_000L, 0L, 25, LocalDate.of(2026, 7, 1), BillingTiming.POSTPAID));
        givenNoCurrentMonthPayments();
        givenSaveReturnsArgument();

        YearMonth effectiveMonth = tenantBillingPolicyManager.updateBillingPolicy(tenant, 550_000L, 0L, 25);

        assertThat(effectiveMonth).isEqualTo(YearMonth.of(2026, 7));
        verify(billingPolicyRepository).save(billingPolicyCaptor.capture());
        assertThat(billingPolicyCaptor.getValue().getBillingTiming()).isEqualTo(BillingTiming.POSTPAID);
    }

    @Test
    void updateReusesSameFutureEffectiveMonthAndDeletesOnlyLaterFutureTerms() {
        TenantBillingPolicy currentPolicy = policy(500_000L, 0L, 5, LocalDate.of(2026, 7, 1));
        TenantBillingPolicy augustPolicy = policy(500_000L, 0L, 5, LocalDate.of(2026, 8, 1));
        TenantBillingPolicy octoberPolicy = policy(600_000L, 20_000L, 10, LocalDate.of(2026, 10, 1));
        TenantBillingPolicyManager tenantBillingPolicyManager = billingPolicyManagerWithCurrentPolicy(currentPolicy);
        givenNoCurrentMonthPayments();
        given(billingPolicyRepository.findByTenantIdAndEffectiveFromMonthAndDeletedAtIsNull(
                        10L, LocalDate.of(2026, 8, 1)))
                .willReturn(Optional.of(augustPolicy));
        given(
                        billingPolicyRepository
                                .findAllByTenantIdAndEffectiveFromMonthGreaterThanAndDeletedAtIsNullOrderByEffectiveFromMonthAsc(
                                        10L, LocalDate.of(2026, 8, 1)))
                .willReturn(List.of(octoberPolicy));
        givenSaveReturnsArgument();

        YearMonth effectiveMonth = tenantBillingPolicyManager.updateBillingPolicy(tenant(), 550_000L, 30_000L, 12);

        assertThat(effectiveMonth).isEqualTo(YearMonth.of(2026, 8));
        assertThat(augustPolicy).satisfies(updated -> {
            assertThat(updated.getRentPrice()).isEqualTo(550_000L);
            assertThat(updated.getMaintenanceFee()).isEqualTo(30_000L);
            assertThat(updated.getPaymentDay()).isEqualTo(12);
            assertThat(updated.getBillingTiming()).isEqualTo(BillingTiming.PREPAID);
        });
        assertThat(octoberPolicy.isDeleted()).isTrue();
        assertThat(currentPolicy.isDeleted()).isFalse();
        verify(billingPolicyRepository).save(augustPolicy);
    }

    @Test
    void getBillingPolicyBuildsLegacyFallbackFromCurrentTenantConfiguration() {
        Tenant tenant = TenantFixture.builder()
                .tenantId(10L)
                .userId(1L)
                .rentPrice(500_000L)
                .paymentDay(25)
                .billingTiming(BillingTiming.POSTPAID)
                .startDate(LocalDate.of(2026, 1, 1))
                .build();
        given(tenantRepository.findByTenantIdAndDeletedAtIsNull(10L)).willReturn(Optional.of(tenant));

        TenantBillingPolicy policy = createBillingPolicyManager().getBillingPolicy(10L, YearMonth.of(2026, 7));

        assertThat(policy.getEffectiveFromMonth()).isEqualTo(LocalDate.of(2026, 1, 1));
        assertThat(policy.getRentPrice()).isEqualTo(500_000L);
        assertThat(policy.getMaintenanceFee()).isZero();
        assertThat(policy.getPaymentDay()).isEqualTo(25);
        assertThat(policy.getBillingTiming()).isEqualTo(BillingTiming.POSTPAID);
    }

    @Test
    void getBillingPoliciesLoadsHistoriesOnceAndResolvesEveryRequestedMonth() {
        Tenant tenant10 = tenant();
        Tenant tenant20 = TenantFixture.builder()
                .tenantId(20L)
                .userId(1L)
                .rentPrice(300_000L)
                .maintenanceFee(30_000L)
                .paymentDay(15)
                .startDate(LocalDate.of(2026, 2, 1))
                .build();
        TenantBillingPolicy januaryPolicy = policy(500_000L, 0L, 25, LocalDate.of(2026, 1, 1));
        TenantBillingPolicy mayPolicy = policy(600_000L, 50_000L, 10, LocalDate.of(2026, 5, 1));
        given(billingPolicyRepository.findAllByTenantIdInAndDeletedAtIsNull(List.of(10L, 20L)))
                .willReturn(List.of(januaryPolicy, mayPolicy));

        Map<Long, Map<YearMonth, TenantBillingPolicy>> policies = createBillingPolicyManager()
                .getBillingPolicies(
                        List.of(tenant10, tenant20),
                        Map.of(
                                10L, List.of(YearMonth.of(2026, 4), YearMonth.of(2026, 6)),
                                20L, List.of(YearMonth.of(2026, 5))));

        assertThat(policies.get(10L).get(YearMonth.of(2026, 4)).getRentPrice()).isEqualTo(500_000L);
        assertThat(policies.get(10L).get(YearMonth.of(2026, 6)).getRentPrice()).isEqualTo(600_000L);
        assertThat(policies.get(20L).get(YearMonth.of(2026, 5))).satisfies(fallback -> {
            assertThat(fallback.getRentPrice()).isEqualTo(300_000L);
            assertThat(fallback.getMaintenanceFee()).isEqualTo(30_000L);
            assertThat(fallback.getPaymentDay()).isEqualTo(15);
        });
        verify(billingPolicyRepository).findAllByTenantIdInAndDeletedAtIsNull(List.of(10L, 20L));
    }

    private TenantBillingPolicyManager createBillingPolicyManager() {
        return createBillingPolicyManager(JULY_TENTH);
    }

    private TenantBillingPolicyManager createBillingPolicyManager(Clock clock) {
        return new TenantBillingPolicyManager(billingPolicyRepository, paymentRepository, tenantRepository, clock);
    }

    private TenantBillingPolicyManager billingPolicyManagerWithCurrentPolicy(TenantBillingPolicy currentPolicy) {
        TenantBillingPolicyManager tenantBillingPolicyManager = spy(createBillingPolicyManager());
        doReturn(currentPolicy).when(tenantBillingPolicyManager).getBillingPolicy(10L, YearMonth.of(2026, 7));
        return tenantBillingPolicyManager;
    }

    private void givenNoCurrentMonthPayments() {
        given(paymentRepository.findAllByUserIdAndTenantIdAndBillingMonthAndDeletedAtIsNull(
                        1L, 10L, LocalDate.of(2026, 7, 1)))
                .willReturn(List.of());
    }

    private void givenSaveReturnsArgument() {
        given(billingPolicyRepository.save(any(TenantBillingPolicy.class)))
                .willAnswer(invocation -> invocation.getArgument(0));
    }

    private Tenant tenant() {
        return TenantFixture.builder()
                .tenantId(10L)
                .userId(1L)
                .rentPrice(500_000L)
                .paymentDay(25)
                .startDate(LocalDate.of(2026, 1, 1))
                .build();
    }

    private TenantBillingPolicy policy(
            long rentPrice, long maintenanceFee, int paymentDay, LocalDate effectiveFromMonth) {
        return policy(rentPrice, maintenanceFee, paymentDay, effectiveFromMonth, BillingTiming.PREPAID);
    }

    private TenantBillingPolicy policy(
            long rentPrice,
            long maintenanceFee,
            int paymentDay,
            LocalDate effectiveFromMonth,
            BillingTiming billingTiming) {
        return TenantBillingPolicy.builder()
                .tenantId(10L)
                .effectiveFromMonth(effectiveFromMonth)
                .rentPrice(rentPrice)
                .maintenanceFee(maintenanceFee)
                .paymentDay(paymentDay)
                .billingTiming(billingTiming)
                .build();
    }
}
