package com.landy.core.rental.payment.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.ZoneId;
import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockito.ArgumentCaptor;
import org.mockito.Captor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.context.ApplicationEventPublisher;

import com.landy.core.fixture.PaymentFixture;
import com.landy.core.fixture.TenantFixture;
import com.landy.core.global.infra.persistence.ConstraintViolationClassifier;
import com.landy.core.rental.payment.domain.entity.Payment;
import com.landy.core.rental.payment.domain.type.PaymentSource;
import com.landy.core.rental.payment.implementation.PaymentAllocationPolicy;
import com.landy.core.rental.payment.implementation.PaymentManager;
import com.landy.core.rental.payment.implementation.PaymentReader;
import com.landy.core.rental.payment.implementation.PaymentWriter;
import com.landy.core.rental.payment.implementation.calculation.DefaultPaymentRuleEngine;
import com.landy.core.rental.payment.infra.persistence.PaymentRepository;
import com.landy.core.rental.tenant.domain.entity.Tenant;
import com.landy.core.rental.tenant.domain.entity.TenantBillingPolicy;
import com.landy.core.rental.tenant.domain.type.BillingCycle;
import com.landy.core.rental.tenant.implementation.TenantBillingPolicyManager;
import com.landy.core.rental.tenant.infra.persistence.TenantRepository;
import com.landy.usecases.global.exception.BusinessException;
import com.landy.usecases.global.exception.ErrorCode;
import com.landy.usecases.rental.payment.application.dto.CreatePaymentCommand;
import com.landy.usecases.rental.payment.application.dto.UpdatePaymentCommand;
import com.landy.usecases.rental.payment.application.type.ExternalPaymentSource;

/** 연 단위 청구 계약의 납부 검증·배분 저장·초기 백필을 검증한다. */
@ExtendWith(MockitoExtension.class)
class YearlyRentPaymentServiceTest {

    private static final ZoneId ZONE_ID = ZoneId.of("Asia/Seoul");
    private static final Clock CLOCK =
            Clock.fixed(Instant.parse("2026-12-10T00:00:00Z"), ZONE_ID); // today = 2026-12-10
    private static final long YEARLY_RENT = 10_000_000L;
    private static final long MAINTENANCE_FEE = 100_000L;

    @Mock
    private PaymentRepository paymentRepository;

    @Mock
    private TenantRepository tenantRepository;

    @Mock
    private TenantBillingPolicyManager tenantBillingPolicyManager;

    @Mock
    private ApplicationEventPublisher eventPublisher;

    @Captor
    private ArgumentCaptor<Payment> paymentCaptor;

    @Captor
    private ArgumentCaptor<List<Payment>> paymentsCaptor;

    private PaymentManager paymentManager;

    private PaymentService paymentService;

    @BeforeEach
    void setUp() {
        org.mockito.Mockito.lenient()
                .when(tenantRepository.findByTenantIdForUpdate(any(Long.class)))
                .thenAnswer(invocation -> {
                    Long tenantId = invocation.getArgument(0);
                    return tenantRepository
                            .findActiveByTenantIdForUpdate(tenantId)
                            .or(() -> Optional.of(
                                    TenantFixture.builder().tenantId(tenantId).build()));
                });
        PaymentAllocationPolicy paymentAllocationPolicy = new PaymentAllocationPolicy();
        paymentManager = new PaymentManager(
                paymentRepository,
                tenantRepository,
                tenantBillingPolicyManager,
                paymentAllocationPolicy,
                new DefaultPaymentRuleEngine(paymentAllocationPolicy),
                eventPublisher,
                new PaymentWriter(
                        paymentRepository,
                        new ConstraintViolationClassifier(),
                        org.mockito.Mockito.mock(jakarta.persistence.EntityManager.class)),
                CLOCK);
        paymentService = new PaymentService(new PaymentReader(paymentRepository, tenantRepository), paymentManager);
    }

    @Test
    @DisplayName("올인클루시브 연세의 비앵커월 납부는 청구가 없어 거절된다")
    void rejectsPaymentForMonthWithoutChargeLine() {
        givenYearlyTenant(0L);
        given(tenantBillingPolicyManager.getBillingPolicy(10L, YearMonth.of(2026, 6)))
                .willReturn(yearlyPolicy(0L));

        assertThatThrownBy(() ->
                        paymentService.createPayment(1L, createRequest(YearMonth.of(2026, 6), 100_000L, null, null)))
                .isInstanceOf(BusinessException.class)
                .extracting("errorCode")
                .isEqualTo(ErrorCode.PAYMENT_NOT_BILLABLE);
    }

    @Test
    @DisplayName("구 클라이언트가 배분을 생략해도 비앵커월 관리비 납부로 배분해 저장한다")
    void storesMaintenanceOnlyAllocationForLegacyRequestInNonAnchorMonth() {
        givenYearlyTenant(MAINTENANCE_FEE);
        given(tenantBillingPolicyManager.getBillingPolicy(10L, YearMonth.of(2026, 6)))
                .willReturn(yearlyPolicy(MAINTENANCE_FEE));
        given(paymentRepository.existsByTenantIdAndBillingMonthAndDeletedAtIsNull(10L, LocalDate.of(2026, 6, 1)))
                .willReturn(false);
        given(paymentRepository.saveAndFlush(any(Payment.class))).willAnswer(invocation -> invocation.getArgument(0));

        paymentService.createPayment(1L, createRequest(YearMonth.of(2026, 6), MAINTENANCE_FEE, null, null));

        verify(paymentRepository).saveAndFlush(paymentCaptor.capture());
        assertThat(paymentCaptor.getValue().getRentAmount()).isZero();
        assertThat(paymentCaptor.getValue().getMaintenanceAmount()).isEqualTo(MAINTENANCE_FEE);
    }

    @Test
    @DisplayName("월중 시작 연세 계약의 첫 달 납부는 관리비를 포함해 배분한다")
    void firstMidMonthPaymentIncludesFullMaintenanceAllocation() {
        Tenant tenant = TenantFixture.builder()
                .tenantId(10L)
                .rentPrice(YEARLY_RENT)
                .maintenanceFee(MAINTENANCE_FEE)
                .paymentDay(5)
                .rentBillingCycle(BillingCycle.ONE_TIME)
                .startDate(LocalDate.of(2026, 3, 20))
                .build();
        given(tenantRepository.findActiveByTenantIdForUpdate(10L)).willReturn(Optional.of(tenant));
        given(tenantBillingPolicyManager.getBillingPolicy(10L, YearMonth.of(2026, 3)))
                .willReturn(yearlyPolicy(MAINTENANCE_FEE));
        given(paymentRepository.saveAndFlush(any(Payment.class))).willAnswer(invocation -> invocation.getArgument(0));

        paymentService.createPayment(
                1L,
                new CreatePaymentCommand(
                        10L,
                        YearMonth.of(2026, 3),
                        LocalDate.of(2026, 3, 20),
                        YEARLY_RENT + MAINTENANCE_FEE,
                        null,
                        null,
                        ExternalPaymentSource.MANUAL));

        verify(paymentRepository).saveAndFlush(paymentCaptor.capture());
        assertThat(paymentCaptor.getValue().getRentAmount()).isEqualTo(YEARLY_RENT);
        assertThat(paymentCaptor.getValue().getMaintenanceAmount()).isEqualTo(MAINTENANCE_FEE);
    }

    @Test
    @DisplayName("명시 배분의 합계가 총액과 다르면 거절된다")
    void rejectsAllocationNotSummingToAmount() {
        givenYearlyTenant(MAINTENANCE_FEE);
        given(tenantBillingPolicyManager.getBillingPolicy(10L, YearMonth.of(2026, 3)))
                .willReturn(yearlyPolicy(MAINTENANCE_FEE));

        assertThatThrownBy(() -> paymentService.createPayment(
                        1L, createRequest(YearMonth.of(2026, 3), YEARLY_RENT + MAINTENANCE_FEE, YEARLY_RENT, 50_000L)))
                .isInstanceOf(BusinessException.class)
                .extracting("errorCode")
                .isEqualTo(ErrorCode.PAYMENT_ALLOCATION_INVALID);
    }

    @Test
    @DisplayName("그 달에 없는 청구 라인으로의 배분은 거절된다")
    void rejectsShareForMissingChargeLine() {
        givenYearlyTenant(0L);
        given(tenantBillingPolicyManager.getBillingPolicy(10L, YearMonth.of(2026, 3)))
                .willReturn(yearlyPolicy(0L));

        // 올인클루시브 앵커월에는 관리비 라인이 없으므로 관리비 몫 명시를 거절한다.
        assertThatThrownBy(() -> paymentService.createPayment(
                        1L, createRequest(YearMonth.of(2026, 3), YEARLY_RENT, YEARLY_RENT - 10_000L, 10_000L)))
                .isInstanceOf(BusinessException.class)
                .extracting("errorCode")
                .isEqualTo(ErrorCode.PAYMENT_ALLOCATION_INVALID);
    }

    @Test
    @DisplayName("명시 배분은 납부 행에 사실로 저장된다")
    void storesStatedAllocation() {
        givenYearlyTenant(MAINTENANCE_FEE);
        given(tenantBillingPolicyManager.getBillingPolicy(10L, YearMonth.of(2026, 3)))
                .willReturn(yearlyPolicy(MAINTENANCE_FEE));
        given(paymentRepository.existsByTenantIdAndBillingMonthAndDeletedAtIsNull(10L, LocalDate.of(2026, 3, 1)))
                .willReturn(false);
        given(paymentRepository.saveAndFlush(any(Payment.class))).willAnswer(invocation -> invocation.getArgument(0));

        paymentService.createPayment(
                1L, createRequest(YearMonth.of(2026, 3), YEARLY_RENT + MAINTENANCE_FEE, YEARLY_RENT, MAINTENANCE_FEE));

        verify(paymentRepository).saveAndFlush(paymentCaptor.capture());
        Payment saved = paymentCaptor.getValue();
        assertThat(saved.getRentAmount()).isEqualTo(YEARLY_RENT);
        assertThat(saved.getMaintenanceAmount()).isEqualTo(MAINTENANCE_FEE);
    }

    @Test
    @DisplayName("배분 없이 총액만 수정하면 현재 청구 조건으로 배분해 다시 저장한다")
    void reallocatesAndStoresWhenAmountChangesWithoutNewAllocation() {
        Payment payment = PaymentFixture.builder()
                .paymentId(100L)
                .billingMonth(LocalDate.of(2026, 3, 1))
                .paidAt(LocalDate.of(2026, 3, 5))
                .amount(YEARLY_RENT + MAINTENANCE_FEE)
                .rentAmount(YEARLY_RENT)
                .maintenanceAmount(MAINTENANCE_FEE)
                .build();
        given(paymentRepository.findByPaymentIdAndDeletedAtIsNull(100L)).willReturn(Optional.of(payment));
        Tenant tenant = TenantFixture.builder()
                .tenantId(10L)
                .rentPrice(YEARLY_RENT)
                .maintenanceFee(MAINTENANCE_FEE)
                .paymentDay(5)
                .rentBillingCycle(BillingCycle.ONE_TIME)
                .startDate(LocalDate.of(2026, 3, 1))
                .build();
        given(tenantRepository.findByTenantIdForUpdate(10L)).willReturn(Optional.of(tenant));
        given(tenantBillingPolicyManager.getBillingPolicy(10L, YearMonth.of(2026, 3)))
                .willReturn(yearlyPolicy(MAINTENANCE_FEE));

        paymentService.updatePayment(1L, 100L, new UpdatePaymentCommand(null, null, YEARLY_RENT, null, null, null));

        assertThat(payment.getAmount()).isEqualTo(YEARLY_RENT);
        assertThat(payment.getRentAmount()).isEqualTo(YEARLY_RENT - MAINTENANCE_FEE);
        assertThat(payment.getMaintenanceAmount()).isEqualTo(MAINTENANCE_FEE);
    }

    @Test
    @DisplayName("올인클루시브 연세의 초기 납부 백필은 도래한 앵커월 회차만 만든다")
    void initialHistoryBackfillsYearlyAnchorsOnly() {
        Tenant tenant = TenantFixture.builder()
                .tenantId(10L)
                .rentPrice(YEARLY_RENT)
                .maintenanceFee(0L)
                .paymentDay(5)
                .rentBillingCycle(BillingCycle.ONE_TIME)
                .startDate(LocalDate.of(2025, 3, 1))
                .build();
        given(tenantRepository.findActiveByTenantIdForUpdate(10L)).willReturn(Optional.of(tenant));
        paymentManager.createInitialPaymentHistory(1L, 10L);

        verify(paymentRepository).saveAllAndFlush(paymentsCaptor.capture());
        List<Payment> initialPayments = paymentsCaptor.getValue();
        assertThat(initialPayments).satisfiesExactly(firstYear -> {
            assertThat(firstYear.getBillingMonth()).isEqualTo(LocalDate.of(2025, 3, 1));
            assertThat(firstYear.getAmount()).isEqualTo(YEARLY_RENT);
            assertThat(firstYear.getRentAmount()).isEqualTo(YEARLY_RENT);
            assertThat(firstYear.getMaintenanceAmount()).isZero();
            assertThat(firstYear.getPaymentSource()).isEqualTo(PaymentSource.INITIALIZED);
        });
    }

    @ParameterizedTest
    @CsvSource({"2025-03-19, 12", "2026-03-19, 24"})
    @DisplayName("월중 시작 연세의 초기 납부는 첫 달 관리비를 포함해 1년 12회 또는 2년 24회만 만든다")
    void initialHistoryIncludesFirstMaintenanceWithoutExtraFinalMonth(LocalDate endDate, int expectedMonths) {
        LocalDate startDate = LocalDate.of(2024, 3, 20);
        Tenant tenant = TenantFixture.builder()
                .tenantId(10L)
                .rentPrice(YEARLY_RENT)
                .maintenanceFee(MAINTENANCE_FEE)
                .paymentDay(5)
                .rentBillingCycle(BillingCycle.ONE_TIME)
                .startDate(startDate)
                .endDate(endDate)
                .build();
        TenantBillingPolicy policy = TenantBillingPolicy.builder()
                .tenantId(10L)
                .effectiveFromMonth(startDate)
                .rentPrice(YEARLY_RENT)
                .maintenanceFee(MAINTENANCE_FEE)
                .paymentDay(5)
                .rentBillingCycle(BillingCycle.ONE_TIME)
                .build();
        given(tenantRepository.findActiveByTenantIdForUpdate(10L)).willReturn(Optional.of(tenant));
        given(tenantBillingPolicyManager.getBillingPolicyHistory(tenant)).willReturn(List.of(policy));

        paymentManager.createInitialPaymentHistory(1L, 10L);

        verify(paymentRepository).saveAllAndFlush(paymentsCaptor.capture());
        List<Payment> initialPayments = paymentsCaptor.getValue();
        assertThat(initialPayments).hasSize(expectedMonths).allSatisfy(payment -> {
            assertThat(payment.getMaintenanceAmount()).isEqualTo(MAINTENANCE_FEE);
            assertThat(payment.getPaymentSource()).isEqualTo(PaymentSource.INITIALIZED);
            assertThat(payment.getAmount()).isEqualTo(payment.getRentAmount() + payment.getMaintenanceAmount());
        });
        assertThat(initialPayments.getFirst().getBillingMonth()).isEqualTo(LocalDate.of(2024, 3, 1));
        assertThat(initialPayments.getFirst().getPaidAt()).isEqualTo(startDate);
        assertThat(initialPayments.getFirst().getAmount()).isEqualTo(YEARLY_RENT + MAINTENANCE_FEE);
        assertThat(initialPayments.getLast().getBillingMonth())
                .isEqualTo(YearMonth.from(startDate)
                        .plusMonths(expectedMonths - 1L)
                        .atDay(1));
        assertThat(initialPayments.stream().mapToLong(Payment::getRentAmount).sum())
                .isEqualTo(YEARLY_RENT);
        if (expectedMonths == 24) {
            assertThat(initialPayments.get(12).getAmount()).isEqualTo(MAINTENANCE_FEE);
        }
    }

    @Test
    @DisplayName("아직 시작하지 않은 첫 연 회차는 초기 납부 백필 대상이 아니다")
    void skipsBackfillForNotYetStartedFirstPeriod() {
        // today(2026-12-10) 기준 계약 시작(12-20) 전 + 납부일(5일)은 이미 지난 조합: due가 시작일로
        // 클램프되므로 도래하지 않은 회차로 판정되어 백필이 생기지 않아야 한다.
        Tenant tenant = TenantFixture.builder()
                .tenantId(10L)
                .rentPrice(YEARLY_RENT)
                .maintenanceFee(MAINTENANCE_FEE)
                .paymentDay(5)
                .rentBillingCycle(BillingCycle.ONE_TIME)
                .startDate(LocalDate.of(2026, 12, 20))
                .build();
        given(tenantRepository.findActiveByTenantIdForUpdate(10L)).willReturn(Optional.of(tenant));
        paymentManager.createInitialPaymentHistory(1L, 10L);

        verify(paymentRepository, never()).saveAllAndFlush(any());
    }

    private void givenYearlyTenant(long maintenanceFee) {
        Tenant tenant = TenantFixture.builder()
                .tenantId(10L)
                .rentPrice(YEARLY_RENT)
                .maintenanceFee(maintenanceFee)
                .paymentDay(5)
                .rentBillingCycle(BillingCycle.ONE_TIME)
                .startDate(LocalDate.of(2026, 3, 1))
                .build();
        given(tenantRepository.findActiveByTenantIdForUpdate(10L)).willReturn(Optional.of(tenant));
    }

    private TenantBillingPolicy yearlyPolicy(long maintenanceFee) {
        return TenantBillingPolicy.builder()
                .tenantId(10L)
                .effectiveFromMonth(LocalDate.of(2026, 3, 1))
                .rentPrice(YEARLY_RENT)
                .maintenanceFee(maintenanceFee)
                .paymentDay(5)
                .rentBillingCycle(BillingCycle.ONE_TIME)
                .build();
    }

    private CreatePaymentCommand createRequest(
            YearMonth billingMonth, long amount, Long rentAmount, Long maintenanceAmount) {
        return new CreatePaymentCommand(
                10L,
                billingMonth,
                LocalDate.of(2026, 3, 5),
                amount,
                rentAmount,
                maintenanceAmount,
                ExternalPaymentSource.MANUAL);
    }
}
