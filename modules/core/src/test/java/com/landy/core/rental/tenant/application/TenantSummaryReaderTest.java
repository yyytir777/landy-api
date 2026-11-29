package com.landy.core.rental.tenant.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.YearMonth;
import java.time.ZoneId;
import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import com.landy.core.fixture.PaymentFixture;
import com.landy.core.fixture.TenantFixture;
import com.landy.core.rental.payment.domain.entity.Payment;
import com.landy.core.rental.payment.infra.persistence.PaymentRepository;
import com.landy.core.rental.tenant.domain.entity.Tenant;
import com.landy.core.rental.tenant.domain.entity.TenantBillingPolicy;
import com.landy.core.rental.tenant.domain.type.BillingTiming;
import com.landy.core.rental.tenant.implementation.TenantBillingPolicyManager;
import com.landy.core.rental.tenant.implementation.TenantSummaryReader;
import com.landy.core.rental.tenant.infra.persistence.TenantRepository;
import com.landy.usecases.global.exception.BusinessException;
import com.landy.usecases.global.exception.ErrorCode;
import com.landy.usecases.rental.tenant.application.dto.TenantSummaryResponse;
import com.landy.usecases.rental.tenant.application.type.ExternalBillingTiming;
import com.landy.usecases.rental.tenant.application.type.ExternalTenantCollectionStatus;

@ExtendWith(MockitoExtension.class)
class TenantSummaryReaderTest {

    private static final ZoneId SEOUL = ZoneId.of("Asia/Seoul");

    @Mock
    private TenantRepository tenantRepository;

    @Mock
    private PaymentRepository paymentRepository;

    @Mock
    private TenantBillingPolicyManager tenantBillingPolicyManager;

    @Test
    @DisplayName("월세를 모두 납부하면 선택 월을 납부 완료로 표시한다")
    void paidMonthReturnsPaidStatusAndAmounts() {
        Tenant tenant = tenant();
        givenTenant(tenant);
        givenPayments(List.of(payment(400_000L)));

        TenantSummaryResponse response =
                tenantSummaryReader(LocalDate.of(2026, 7, 10)).getTenantSummary(1L, 10L, YearMonth.of(2026, 7));

        assertThat(response.tenantId()).isEqualTo(10L);
        assertThat(response.billingMonth()).isEqualTo("2026-07");
        assertThat(response.calculatedAt()).isEqualTo(LocalDateTime.of(2026, 7, 10, 12, 0));
        assertThat(response.status()).isEqualTo(ExternalTenantCollectionStatus.PAID);
        assertThat(response.depositAmount()).isEqualTo(10_000_000L);
        assertThat(response.rentAmount()).isEqualTo(400_000L);
        assertThat(response.paidAmount()).isEqualTo(400_000L);
        assertThat(response.remainingAmount()).isZero();
        assertThat(response.statusAmount()).isEqualTo(400_000L);
    }

    @Test
    @DisplayName("현재 월 납부일까지 남은 월세는 납부 예정으로 표시한다")
    void currentMonthBeforeDueDateReturnsScheduled() {
        givenTenant(tenant());
        givenPayments(List.of(payment(100_000L)));

        TenantSummaryResponse response =
                tenantSummaryReader(LocalDate.of(2026, 7, 20)).getTenantSummary(1L, 10L, YearMonth.of(2026, 7));

        assertThat(response.status()).isEqualTo(ExternalTenantCollectionStatus.SCHEDULED);
        assertThat(response.paidAmount()).isEqualTo(100_000L);
        assertThat(response.remainingAmount()).isEqualTo(300_000L);
        assertThat(response.statusAmount()).isEqualTo(300_000L);
    }

    @Test
    @DisplayName("현재 월 납부일이 지나면 남은 월세를 미납으로 표시한다")
    void currentMonthAfterDueDateReturnsUnpaid() {
        givenTenant(tenant());
        givenPayments(List.of());

        TenantSummaryResponse response =
                tenantSummaryReader(LocalDate.of(2026, 7, 21)).getTenantSummary(1L, 10L, YearMonth.of(2026, 7));

        assertThat(response.status()).isEqualTo(ExternalTenantCollectionStatus.UNPAID);
        assertThat(response.statusAmount()).isEqualTo(400_000L);
    }

    @Test
    @DisplayName("과거 월에 남은 월세는 다음 납부일 당일부터 장기로 표시하고 청구 월 기준으로 조회한다")
    void historicalMonthReturnsOverdueAndQueriesByBillingMonthOnly() {
        givenTenant(tenant());
        givenPayments(List.of());

        TenantSummaryResponse response =
                tenantSummaryReader(LocalDate.of(2026, 8, 20)).getTenantSummary(1L, 10L, YearMonth.of(2026, 7));

        assertThat(response.status()).isEqualTo(ExternalTenantCollectionStatus.OVERDUE);
        verify(paymentRepository)
                .findAllByUserIdAndTenantIdAndBillingMonthAndDeletedAtIsNull(1L, 10L, LocalDate.of(2026, 7, 1));
    }

    @Test
    @DisplayName("미래 월에 남은 월세는 납부 예정으로 표시한다")
    void futureMonthReturnsScheduled() {
        givenTenant(tenant());
        givenPayments(List.of());

        TenantSummaryResponse response =
                tenantSummaryReader(LocalDate.of(2026, 7, 10)).getTenantSummary(1L, 10L, YearMonth.of(2026, 8));

        assertThat(response.status()).isEqualTo(ExternalTenantCollectionStatus.SCHEDULED);
    }

    @Test
    @DisplayName("초과 납부액은 월세까지만 반영한다")
    void overpaymentIsCappedAtRentAmount() {
        givenTenant(tenant());
        givenPayments(List.of(payment(500_000L)));

        TenantSummaryResponse response =
                tenantSummaryReader(LocalDate.of(2026, 7, 10)).getTenantSummary(1L, 10L, YearMonth.of(2026, 7));

        assertThat(response.status()).isEqualTo(ExternalTenantCollectionStatus.PAID);
        assertThat(response.paidAmount()).isEqualTo(400_000L);
        assertThat(response.remainingAmount()).isZero();
    }

    @Test
    @DisplayName("계약 시작 월과 종료 월은 조회할 수 있다")
    void contractBoundaryMonthsAreIncluded() {
        givenTenant(tenant());
        givenPayments(List.of());
        TenantSummaryReader tenantSummaryReader = tenantSummaryReader(LocalDate.of(2026, 7, 10));

        TenantSummaryResponse startMonth = tenantSummaryReader.getTenantSummary(1L, 10L, YearMonth.of(2026, 4));
        TenantSummaryResponse endMonth = tenantSummaryReader.getTenantSummary(1L, 10L, YearMonth.of(2026, 8));

        assertThat(startMonth.billingMonth()).isEqualTo("2026-04");
        assertThat(endMonth.billingMonth()).isEqualTo("2026-08");
    }

    @Test
    @DisplayName("청구 없는 계약 시작 월도 0원 완납으로 조회한다")
    void startMonthWithoutChargeIsReadable() {
        Tenant tenant = TenantFixture.builder()
                .tenantId(10L)
                .userId(1L)
                .propertyId(1L)
                .rentPrice(400_000L)
                .depositAmount(10_000_000L)
                .paymentDay(10)
                .startDate(LocalDate.of(2026, 3, 22))
                .endDate(LocalDate.of(2026, 7, 31))
                .build();
        givenTenant(tenant);

        givenPayments(List.of());
        TenantSummaryResponse response =
                tenantSummaryReader(LocalDate.of(2026, 3, 8)).getTenantSummary(1L, 10L, YearMonth.of(2026, 3));

        assertThat(response.status()).isEqualTo(ExternalTenantCollectionStatus.PAID);
        assertThat(response.totalMonthlyCharge()).isZero();
        assertThat(response.paymentDueDate()).isNull();
        assertThat(response.paidAmount()).isZero();
        assertThat(response.remainingAmount()).isZero();
    }

    @Test
    @DisplayName("청구 없는 계약 종료 월도 0원 완납으로 조회한다")
    void endMonthWithoutChargeIsReadable() {
        Tenant tenant = TenantFixture.builder()
                .tenantId(10L)
                .userId(1L)
                .propertyId(1L)
                .rentPrice(400_000L)
                .depositAmount(10_000_000L)
                .paymentDay(20)
                .startDate(LocalDate.of(2026, 1, 1))
                .endDate(LocalDate.of(2026, 3, 15))
                .build();
        givenTenant(tenant);

        givenPayments(List.of());
        TenantSummaryResponse response =
                tenantSummaryReader(LocalDate.of(2026, 3, 8)).getTenantSummary(1L, 10L, YearMonth.of(2026, 3));

        assertThat(response.status()).isEqualTo(ExternalTenantCollectionStatus.PAID);
        assertThat(response.totalMonthlyCharge()).isZero();
        assertThat(response.paymentDueDate()).isNull();
        assertThat(response.paidAmount()).isZero();
        assertThat(response.remainingAmount()).isZero();
    }

    @Test
    @DisplayName("말일보다 큰 납부일은 월말로 보정해 실제 계약일 안이면 조회한다")
    void clampsDueDayToMonthEndBeforeCheckingContract() {
        Tenant tenant = TenantFixture.builder()
                .tenantId(10L)
                .userId(1L)
                .propertyId(1L)
                .rentPrice(400_000L)
                .depositAmount(10_000_000L)
                .paymentDay(31)
                .startDate(LocalDate.of(2026, 2, 28))
                .endDate(LocalDate.of(2026, 2, 28))
                .build();
        givenTenant(tenant);
        givenPayments(List.of());

        TenantSummaryResponse response =
                tenantSummaryReader(LocalDate.of(2026, 3, 1)).getTenantSummary(1L, 10L, YearMonth.of(2026, 2));

        assertThat(response.billingMonth()).isEqualTo("2026-02");
        assertThat(response.status()).isEqualTo(ExternalTenantCollectionStatus.UNPAID);
        assertThat(response.remainingAmount()).isEqualTo(400_000L);
    }

    @Test
    @DisplayName("계약 기간 밖의 월은 납부 조회 전에 거부한다")
    void monthOutsideContractThrowsDedicatedError() {
        givenTenant(tenant());

        assertThatThrownBy(() ->
                        tenantSummaryReader(LocalDate.of(2026, 7, 10)).getTenantSummary(1L, 10L, YearMonth.of(2026, 3)))
                .isInstanceOf(BusinessException.class)
                .extracting("errorCode")
                .isEqualTo(ErrorCode.TENANT_BILLING_MONTH_OUTSIDE_CONTRACT);
        verifyNoInteractions(paymentRepository);
    }

    @Test
    @DisplayName("없는 임차인은 404로 처리한다")
    void missingTenantThrowsNotFound() {
        given(tenantRepository.findByTenantIdAndDeletedAtIsNull(10L)).willReturn(Optional.empty());

        assertThatThrownBy(() ->
                        tenantSummaryReader(LocalDate.of(2026, 7, 10)).getTenantSummary(1L, 10L, YearMonth.of(2026, 7)))
                .isInstanceOf(BusinessException.class)
                .extracting("errorCode")
                .isEqualTo(ErrorCode.TENANT_NOT_FOUND);
        verifyNoInteractions(paymentRepository);
    }

    @Test
    @DisplayName("타인 임차인은 403으로 처리한다")
    void otherUsersTenantThrowsForbidden() {
        givenTenant(TenantFixture.builder().tenantId(10L).userId(999L).build());

        assertThatThrownBy(() ->
                        tenantSummaryReader(LocalDate.of(2026, 7, 10)).getTenantSummary(1L, 10L, YearMonth.of(2026, 7)))
                .isInstanceOf(BusinessException.class)
                .extracting("errorCode")
                .isEqualTo(ErrorCode.TENANT_FORBIDDEN);
        verifyNoInteractions(paymentRepository);
    }

    @Test
    @DisplayName("선택 월에 적용되는 청구 정책으로 금액과 납부 예정일을 계산한다")
    void summaryUsesSelectedMonthBillingPolicyForAmountsAndDueDate() {
        Tenant tenant = TenantFixture.builder()
                .tenantId(10L)
                .userId(1L)
                .rentPrice(400_000L)
                .paymentDay(5)
                .startDate(LocalDate.of(2026, 1, 1))
                .build();
        TenantBillingPolicy julyPolicy = TenantBillingPolicy.builder()
                .tenantId(10L)
                .effectiveFromMonth(LocalDate.of(2026, 7, 1))
                .rentPrice(500_000L)
                .maintenanceFee(50_000L)
                .paymentDay(25)
                .build();
        given(tenantRepository.findByTenantIdAndDeletedAtIsNull(10L)).willReturn(Optional.of(tenant));
        given(tenantBillingPolicyManager.getBillingPolicy(10L, YearMonth.of(2026, 7)))
                .willReturn(julyPolicy);
        given(paymentRepository.findAllByUserIdAndTenantIdAndBillingMonthAndDeletedAtIsNull(
                        1L, 10L, LocalDate.of(2026, 7, 1)))
                .willReturn(List.of(PaymentFixture.builder()
                        .tenantId(10L)
                        .userId(1L)
                        .billingMonth(LocalDate.of(2026, 7, 1))
                        .paidAt(LocalDate.of(2026, 7, 10))
                        .amount(500_000L)
                        .build()));

        TenantSummaryResponse response =
                tenantSummaryReader(LocalDate.of(2026, 7, 20)).getTenantSummary(1L, 10L, YearMonth.of(2026, 7));

        assertThat(response.status()).isEqualTo(ExternalTenantCollectionStatus.SCHEDULED);
        assertThat(response.billingMonth()).isEqualTo("2026-07");
        assertThat(response.rentAmount()).isEqualTo(500_000L);
        assertThat(response.maintenanceFee()).isEqualTo(50_000L);
        assertThat(response.totalMonthlyCharge()).isEqualTo(550_000L);
        assertThat(response.paymentDay()).isEqualTo(25);
        assertThat(response.billingTiming()).isEqualTo(ExternalBillingTiming.PREPAID);
        assertThat(response.paymentDueDate()).isEqualTo(LocalDate.of(2026, 7, 25));
        assertThat(response.paidAmount()).isEqualTo(500_000L);
        assertThat(response.remainingAmount()).isEqualTo(50_000L);
        assertThat(response.paidAmount() + response.remainingAmount()).isEqualTo(response.totalMonthlyCharge());
    }

    @Test
    @DisplayName("후불은 다음 달 납부일로 상태를 판정하고 종료된 계약의 마지막 귀속월을 유지한다")
    void postpaidSummaryUsesNextMonthDueDateAndKeepsFinalEndedContractBilling() {
        Tenant tenant = TenantFixture.builder()
                .tenantId(10L)
                .userId(1L)
                .rentPrice(500_000L)
                .paymentDay(25)
                .billingTiming(BillingTiming.POSTPAID)
                .startDate(LocalDate.of(2026, 7, 1))
                .endDate(LocalDate.of(2026, 7, 31))
                .build();
        TenantBillingPolicy julyPolicy = TenantBillingPolicy.builder()
                .tenantId(10L)
                .effectiveFromMonth(LocalDate.of(2026, 7, 1))
                .rentPrice(500_000L)
                .maintenanceFee(0L)
                .paymentDay(25)
                .billingTiming(BillingTiming.POSTPAID)
                .build();
        given(tenantRepository.findByTenantIdAndDeletedAtIsNull(10L)).willReturn(Optional.of(tenant));
        given(tenantBillingPolicyManager.getBillingPolicy(10L, YearMonth.of(2026, 7)))
                .willReturn(julyPolicy);
        given(paymentRepository.findAllByUserIdAndTenantIdAndBillingMonthAndDeletedAtIsNull(
                        1L, 10L, LocalDate.of(2026, 7, 1)))
                .willReturn(List.of());

        TenantSummaryResponse onDueDate =
                tenantSummaryReader(LocalDate.of(2026, 8, 25)).getTenantSummary(1L, 10L, YearMonth.of(2026, 7));
        TenantSummaryResponse afterDueDate =
                tenantSummaryReader(LocalDate.of(2026, 8, 26)).getTenantSummary(1L, 10L, YearMonth.of(2026, 7));
        TenantSummaryResponse nextMonth =
                tenantSummaryReader(LocalDate.of(2026, 9, 1)).getTenantSummary(1L, 10L, YearMonth.of(2026, 7));

        assertThat(onDueDate.status()).isEqualTo(ExternalTenantCollectionStatus.SCHEDULED);
        assertThat(afterDueDate.status()).isEqualTo(ExternalTenantCollectionStatus.UNPAID);
        assertThat(nextMonth.status()).isEqualTo(ExternalTenantCollectionStatus.UNPAID);
        TenantSummaryResponse nextCycle =
                tenantSummaryReader(LocalDate.of(2026, 9, 25)).getTenantSummary(1L, 10L, YearMonth.of(2026, 7));
        assertThat(nextCycle.status()).isEqualTo(ExternalTenantCollectionStatus.OVERDUE);
        assertThat(onDueDate.billingMonth()).isEqualTo("2026-07");
        assertThat(onDueDate.billingTiming()).isEqualTo(ExternalBillingTiming.POSTPAID);
        assertThat(onDueDate.paymentDueDate()).isEqualTo(LocalDate.of(2026, 8, 25));
    }

    @Test
    @DisplayName("후불은 직전 귀속월이 미납이어도 요청한 귀속월을 그대로 계산한다")
    void postpaidSummaryKeepsRequestedServiceMonthEvenWhenPreviousMonthIsUnpaid() {
        // 직전 귀속월(7월)이 미납이어도 요청한 8월 귀속 회차를 그대로 계산한다.
        // 응답 월을 직전 회차로 옮기면 같은 요청의 의미가 Payment 유무에 따라 달라진다.
        Tenant tenant = TenantFixture.builder()
                .tenantId(10L)
                .userId(1L)
                .rentPrice(600_000L)
                .paymentDay(5)
                .billingTiming(BillingTiming.POSTPAID)
                .startDate(LocalDate.of(2026, 1, 1))
                .build();
        given(tenantRepository.findByTenantIdAndDeletedAtIsNull(10L)).willReturn(Optional.of(tenant));
        given(tenantBillingPolicyManager.getBillingPolicy(10L, YearMonth.of(2026, 8)))
                .willReturn(billingPolicy(YearMonth.of(2026, 8), 600_000L, 0L, 5, BillingTiming.POSTPAID));
        given(paymentRepository.findAllByUserIdAndTenantIdAndBillingMonthAndDeletedAtIsNull(
                        1L, 10L, LocalDate.of(2026, 8, 1)))
                .willReturn(List.of());

        TenantSummaryResponse response =
                tenantSummaryReader(LocalDate.of(2026, 8, 20)).getTenantSummary(1L, 10L, YearMonth.of(2026, 8));

        assertThat(response.billingMonth()).isEqualTo("2026-08");
        assertThat(response.rentAmount()).isEqualTo(600_000L);
        assertThat(response.paymentDay()).isEqualTo(5);
        assertThat(response.paymentDueDate()).isEqualTo(LocalDate.of(2026, 9, 5));
        assertThat(response.status()).isEqualTo(ExternalTenantCollectionStatus.SCHEDULED);
    }

    @Test
    @DisplayName("종료된 후불 계약의 마지막 귀속월은 완납 뒤에도 같은 월로 조회한다")
    void endedPostpaidContractStillReportsFinalBillingMonthAfterItIsPaid() {
        // 계약 종료 뒤 납부하는 마지막 후불 회차는 완납 이후에도 같은 월로 조회할 수 있어야 한다.
        Tenant tenant = TenantFixture.builder()
                .tenantId(10L)
                .userId(1L)
                .rentPrice(500_000L)
                .paymentDay(5)
                .billingTiming(BillingTiming.POSTPAID)
                .startDate(LocalDate.of(2026, 1, 1))
                .endDate(LocalDate.of(2026, 7, 31))
                .build();
        given(tenantRepository.findByTenantIdAndDeletedAtIsNull(10L)).willReturn(Optional.of(tenant));
        given(tenantBillingPolicyManager.getBillingPolicy(10L, YearMonth.of(2026, 7)))
                .willReturn(billingPolicy(YearMonth.of(2026, 7), 500_000L, 0L, 5, BillingTiming.POSTPAID));
        given(paymentRepository.findAllByUserIdAndTenantIdAndBillingMonthAndDeletedAtIsNull(
                        1L, 10L, LocalDate.of(2026, 7, 1)))
                .willReturn(List.of(PaymentFixture.builder()
                        .tenantId(10L)
                        .userId(1L)
                        .billingMonth(LocalDate.of(2026, 7, 1))
                        .paidAt(LocalDate.of(2026, 8, 5))
                        .amount(500_000L)
                        .build()));

        TenantSummaryResponse response =
                tenantSummaryReader(LocalDate.of(2026, 8, 6)).getTenantSummary(1L, 10L, YearMonth.of(2026, 7));

        assertThat(response.billingMonth()).isEqualTo("2026-07");
        assertThat(response.status()).isEqualTo(ExternalTenantCollectionStatus.PAID);
        assertThat(response.paymentDueDate()).isEqualTo(LocalDate.of(2026, 8, 5));
        assertThat(response.remainingAmount()).isZero();
    }

    private TenantSummaryReader tenantSummaryReader(LocalDate today) {
        Clock clock = Clock.fixed(today.atTime(LocalTime.NOON).atZone(SEOUL).toInstant(), SEOUL);
        return new TenantSummaryReader(tenantRepository, paymentRepository, tenantBillingPolicyManager, clock);
    }

    private void givenTenant(Tenant tenant) {
        given(tenantRepository.findByTenantIdAndDeletedAtIsNull(10L)).willReturn(Optional.of(tenant));
        lenient()
                .when(tenantBillingPolicyManager.getBillingPolicy(eq(tenant.getTenantId()), any(YearMonth.class)))
                .thenAnswer(invocation -> billingPolicy(tenant, invocation.getArgument(1)));
    }

    private void givenPayments(List<Payment> payments) {
        given(paymentRepository.findAllByUserIdAndTenantIdAndBillingMonthAndDeletedAtIsNull(
                        org.mockito.ArgumentMatchers.eq(1L),
                        org.mockito.ArgumentMatchers.eq(10L),
                        org.mockito.ArgumentMatchers.any(LocalDate.class)))
                .willReturn(payments);
    }

    private Tenant tenant() {
        return TenantFixture.builder()
                .tenantId(10L)
                .userId(1L)
                .propertyId(1L)
                .rentPrice(400_000L)
                .depositAmount(10_000_000L)
                .paymentDay(20)
                .startDate(LocalDate.of(2026, 4, 15))
                .endDate(LocalDate.of(2026, 8, 31))
                .build();
    }

    private Payment payment(long amount) {
        return PaymentFixture.builder()
                .paymentId(100L)
                .userId(1L)
                .tenantId(10L)
                .billingMonth(LocalDate.of(2026, 7, 1))
                .paidAt(LocalDate.of(2026, 7, 10))
                .amount(amount)
                .build();
    }

    private TenantBillingPolicy billingPolicy(Tenant tenant, YearMonth effectiveFromMonth) {
        return TenantBillingPolicy.builder()
                .tenantId(tenant.getTenantId())
                .effectiveFromMonth(effectiveFromMonth.atDay(1))
                .rentPrice(tenant.getRentPrice())
                .maintenanceFee(tenant.getMaintenanceFee())
                .paymentDay(tenant.getPaymentDay())
                .build();
    }

    /** 기존 billingPolicy(Tenant, YearMonth)와 달리 청구 시점(선불·후불)까지 직접 지정한다. */
    private TenantBillingPolicy billingPolicy(
            YearMonth effectiveFromMonth,
            long rentPrice,
            long maintenanceFee,
            int paymentDay,
            BillingTiming billingTiming) {
        return TenantBillingPolicy.builder()
                .tenantId(10L)
                .effectiveFromMonth(effectiveFromMonth.atDay(1))
                .rentPrice(rentPrice)
                .maintenanceFee(maintenanceFee)
                .paymentDay(paymentDay)
                .billingTiming(billingTiming)
                .build();
    }
}
