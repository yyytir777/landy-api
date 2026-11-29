package com.landy.core.rental.tenant.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.lenient;

import java.time.Clock;
import java.time.LocalDate;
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
import com.landy.core.rental.payment.implementation.PaymentAllocationPolicy;
import com.landy.core.rental.payment.implementation.calculation.DefaultPaymentRuleEngine;
import com.landy.core.rental.payment.infra.persistence.PaymentRepository;
import com.landy.core.rental.tenant.domain.entity.Tenant;
import com.landy.core.rental.tenant.domain.entity.TenantBillingPolicy;
import com.landy.core.rental.tenant.domain.type.BillingTiming;
import com.landy.core.rental.tenant.implementation.OldestOutstandingBillingCalculator;
import com.landy.core.rental.tenant.implementation.TenantBillingDataLoader;
import com.landy.core.rental.tenant.implementation.TenantCollectionReader;
import com.landy.core.rental.tenant.infra.persistence.TenantBillingPolicyRepository;
import com.landy.core.rental.tenant.infra.persistence.TenantRepository;
import com.landy.usecases.global.exception.BusinessException;
import com.landy.usecases.global.exception.ErrorCode;
import com.landy.usecases.rental.tenant.application.dto.TenantCollectionResponse;
import com.landy.usecases.rental.tenant.application.dto.TenantOutstandingBilling;
import com.landy.usecases.rental.tenant.application.type.ExternalTenantCollectionStatus;

@ExtendWith(MockitoExtension.class)
class TenantCollectionReaderTest {

    private static final ZoneId SEOUL = ZoneId.of("Asia/Seoul");

    @Mock
    private TenantRepository tenantRepository;

    @Mock
    private TenantBillingPolicyRepository billingPolicyRepository;

    @Mock
    private PaymentRepository paymentRepository;

    @Test
    @DisplayName("관리비가 오르기 전 회차는 당시 금액으로 완납 판정해 미납으로 잡지 않는다")
    void doesNotRecalculatePastBillingsWithLatestCharge() {
        // 최신 관리비는 140,000이지만 8월 회차에 적용된 정책은 90,000이다.
        // 최신 금액으로 재계산하면 매월 50,000씩 미납으로 잡힌다.
        Tenant tenant = tenant(LocalDate.of(2026, 6, 1), null, 600_000L, 140_000L, 5);
        givenTenant(tenant);
        givenPolicies(policy("2026-06", 600_000L, 90_000L, 5), policy("2026-09", 600_000L, 140_000L, 5));
        givenPayments(payment("2026-06", 690_000L), payment("2026-07", 690_000L), payment("2026-08", 690_000L));

        TenantCollectionResponse response =
                tenantCollectionReader(LocalDate.of(2026, 8, 20)).getTenantCollection(1L, 10L);

        assertThat(response.outstandingBillings()).isEmpty();
        assertThat(response.outstandingAmount()).isZero();
        assertThat(response.status()).isEqualTo(ExternalTenantCollectionStatus.PAID);
        assertThat(response.overdueDays()).isNull();
    }

    @Test
    @DisplayName("월세가 오르기 전 회차도 인상 전 금액으로 완납 판정한다")
    void usesPolicySnapshotForRentIncrease() {
        Tenant tenant = tenant(LocalDate.of(2026, 6, 1), null, 550_000L, 0L, 5);
        givenTenant(tenant);
        givenPolicies(policy("2026-06", 500_000L, 0L, 5), policy("2026-08", 550_000L, 0L, 5));
        givenPayments(payment("2026-06", 500_000L), payment("2026-07", 500_000L), payment("2026-08", 550_000L));

        TenantCollectionResponse response =
                tenantCollectionReader(LocalDate.of(2026, 8, 20)).getTenantCollection(1L, 10L);

        assertThat(response.outstandingBillings()).isEmpty();
        assertThat(response.status()).isEqualTo(ExternalTenantCollectionStatus.PAID);
    }

    @Test
    @DisplayName("이월 연체가 없는 당월 미납은 UNPAID이고 회차 금액은 그 월의 정책을 따른다")
    void currentMonthOutstandingWithoutCarryOverIsUnpaid() {
        givenTenant(tenant(LocalDate.of(2026, 8, 1), null, 500_000L, 50_000L, 5));
        givenPolicies(policy("2026-08", 500_000L, 50_000L, 5));
        givenPayments();

        TenantCollectionResponse response =
                tenantCollectionReader(LocalDate.of(2026, 8, 20)).getTenantCollection(1L, 10L);

        assertThat(response.status()).isEqualTo(ExternalTenantCollectionStatus.UNPAID);
        assertThat(response.overdueAmount()).isZero();
        assertThat(response.unpaidAmount()).isEqualTo(550_000L);
        assertThat(response.outstandingAmount()).isEqualTo(550_000L);
        assertThat(response.outstandingMonthCount()).isEqualTo(1);
        assertThat(response.overdueDays()).isEqualTo(15);
        assertThat(response.outstandingBillings()).singleElement().satisfies(billing -> {
            assertThat(billing.billingMonth()).isEqualTo("2026-08");
            assertThat(billing.paymentDueDate()).isEqualTo(LocalDate.of(2026, 8, 5));
            assertThat(billing.status()).isEqualTo(ExternalTenantCollectionStatus.UNPAID);
            assertThat(billing.rentAmount()).isEqualTo(500_000L);
            assertThat(billing.maintenanceFee()).isEqualTo(50_000L);
            assertThat(billing.totalMonthlyCharge()).isEqualTo(550_000L);
            assertThat(billing.paidAmount()).isZero();
            assertThat(billing.remainingAmount()).isEqualTo(550_000L);
            assertThat(billing.overdueDays()).isEqualTo(15);
        });
    }

    @Test
    @DisplayName("이월 연체가 있으면 당월 잔액도 연체로 승격하고 오래된 순으로 정렬한다")
    void promotesCurrentMonthRemainderWhenCarryOverExists() {
        givenTenant(tenant(LocalDate.of(2026, 6, 1), null, 500_000L, 0L, 5));
        givenPolicies(policy("2026-06", 500_000L, 0L, 5));
        givenPayments();

        TenantCollectionResponse response =
                tenantCollectionReader(LocalDate.of(2026, 8, 20)).getTenantCollection(1L, 10L);

        assertThat(response.status()).isEqualTo(ExternalTenantCollectionStatus.OVERDUE);
        assertThat(response.overdueAmount()).isEqualTo(1_500_000L);
        assertThat(response.unpaidAmount()).isZero();
        assertThat(response.outstandingAmount()).isEqualTo(1_500_000L);
        assertThat(response.outstandingMonthCount()).isEqualTo(3);
        assertThat(response.outstandingBillings())
                .extracting(TenantOutstandingBilling::billingMonth)
                .containsExactly("2026-06", "2026-07", "2026-08");
        assertThat(response.overdueDays()).isEqualTo(76);
    }

    @Test
    @DisplayName("후불의 직전 귀속월 미납도 다음 납부 주기 전까지 일반 미납이다")
    void postpaidPreviousMonthRemainsUnpaidUntilNextDueDate() {
        givenTenant(postpaidTenant(LocalDate.of(2026, 6, 1)));
        givenPolicies(policy("2026-06", 500_000L, 0L, 5, BillingTiming.POSTPAID));
        givenPayments(payment("2026-06", 500_000L));

        TenantCollectionResponse response =
                tenantCollectionReader(LocalDate.of(2026, 8, 20)).getTenantCollection(1L, 10L);

        assertThat(response.status()).isEqualTo(ExternalTenantCollectionStatus.UNPAID);
        assertThat(response.overdueAmount()).isZero();
        assertThat(response.unpaidAmount()).isEqualTo(500_000L);
        assertThat(response.outstandingBillings()).singleElement().satisfies(billing -> {
            assertThat(billing.billingMonth()).isEqualTo("2026-07");
            assertThat(billing.paymentDueDate()).isEqualTo(LocalDate.of(2026, 8, 5));
            assertThat(billing.status()).isEqualTo(ExternalTenantCollectionStatus.UNPAID);
            assertThat(billing.overdueDays()).isEqualTo(15);
        });
    }

    @Test
    @DisplayName("30일 납부가 하루 밀려 달을 넘어도 다음 납부일 전까지 일반 미납이다")
    void monthTurnoverDoesNotPromoteRecentMissedPayment() {
        givenTenant(tenant(LocalDate.of(2026, 9, 1), null, 500_000L, 0L, 30));
        givenPolicies(policy("2026-09", 500_000L, 0L, 30));
        givenPayments();

        TenantCollectionResponse response =
                tenantCollectionReader(LocalDate.of(2026, 10, 1)).getTenantCollection(1L, 10L);

        assertThat(response.status()).isEqualTo(ExternalTenantCollectionStatus.UNPAID);
        assertThat(response.unpaidAmount()).isEqualTo(500_000L);
        assertThat(response.overdueAmount()).isZero();
        assertThat(response.outstandingBillings()).singleElement().satisfies(billing -> {
            assertThat(billing.billingMonth()).isEqualTo("2026-09");
            assertThat(billing.status()).isEqualTo(ExternalTenantCollectionStatus.UNPAID);
            assertThat(billing.overdueDays()).isEqualTo(1);
        });
    }

    @Test
    @DisplayName("다음 납부일 당일부터 장기 연체이며 당일 도래한 회차도 함께 수납할 수 있다")
    void nextDueDatePromotesOverdueAndIncludesTodayBilling() {
        givenTenant(tenant(LocalDate.of(2026, 9, 1), null, 500_000L, 0L, 30));
        givenPolicies(policy("2026-09", 500_000L, 0L, 30));
        givenPayments();

        TenantCollectionResponse response =
                tenantCollectionReader(LocalDate.of(2026, 10, 30)).getTenantCollection(1L, 10L);

        assertThat(response.status()).isEqualTo(ExternalTenantCollectionStatus.OVERDUE);
        assertThat(response.overdueAmount()).isEqualTo(1_000_000L);
        assertThat(response.unpaidAmount()).isZero();
        assertThat(response.outstandingMonthCount()).isEqualTo(2);
        assertThat(response.outstandingBillings())
                .extracting(TenantOutstandingBilling::billingMonth)
                .containsExactly("2026-09", "2026-10");
        assertThat(response.outstandingBillings().get(1).status()).isEqualTo(ExternalTenantCollectionStatus.UNPAID);
        assertThat(response.outstandingBillings().get(1).overdueDays()).isZero();
    }

    @Test
    @DisplayName("다음 회차를 이미 완납해도 이전 회차는 다음 납부일부터 장기 연체다")
    void nextPaidBillingDoesNotResetPreviousOverdue() {
        givenTenant(tenant(LocalDate.of(2026, 9, 1), null, 500_000L, 0L, 30));
        givenPolicies(policy("2026-09", 500_000L, 0L, 30));
        givenPayments(payment("2026-10", 500_000L));

        TenantCollectionResponse response =
                tenantCollectionReader(LocalDate.of(2026, 10, 30)).getTenantCollection(1L, 10L);

        assertThat(response.status()).isEqualTo(ExternalTenantCollectionStatus.OVERDUE);
        assertThat(response.overdueAmount()).isEqualTo(500_000L);
        assertThat(response.outstandingBillings()).singleElement().satisfies(billing -> {
            assertThat(billing.billingMonth()).isEqualTo("2026-09");
            assertThat(billing.status()).isEqualTo(ExternalTenantCollectionStatus.OVERDUE);
        });
    }

    @Test
    @DisplayName("종료 계약의 마지막 미납도 다음 납부일 전에는 일반 미납이다")
    void endedContractKeepsRecentFinalBillingUnpaid() {
        givenTenant(tenant(LocalDate.of(2026, 9, 1), LocalDate.of(2026, 9, 30), 500_000L, 0L, 30));
        givenPolicies(policy("2026-09", 500_000L, 0L, 30));
        givenPayments();

        TenantCollectionResponse response =
                tenantCollectionReader(LocalDate.of(2026, 10, 1)).getTenantCollection(1L, 10L);

        assertThat(response.status()).isEqualTo(ExternalTenantCollectionStatus.UNPAID);
        assertThat(response.outstandingAmount()).isEqualTo(500_000L);
        assertThat(response.overdueAmount()).isZero();
        assertThat(response.outstandingMonthCount()).isEqualTo(1);
    }

    @Test
    @DisplayName("후불의 당월 귀속 회차는 납부 예정일이 다음 달이라 미정산에 넣지 않는다")
    void postpaidCurrentMonthIsNotOutstandingYet() {
        givenTenant(postpaidTenant(LocalDate.of(2026, 8, 1)));
        givenPolicies(policy("2026-08", 500_000L, 0L, 5, BillingTiming.POSTPAID));
        givenPayments();

        TenantCollectionResponse response =
                tenantCollectionReader(LocalDate.of(2026, 8, 20)).getTenantCollection(1L, 10L);

        assertThat(response.outstandingBillings()).isEmpty();
        assertThat(response.status()).isEqualTo(ExternalTenantCollectionStatus.SCHEDULED);
    }

    @Test
    @DisplayName("부분 납부한 월은 납부액을 반영한 잔액만 미정산으로 남긴다")
    void partiallyPaidMonthKeepsOnlyRemainder() {
        givenTenant(tenant(LocalDate.of(2026, 8, 1), null, 500_000L, 50_000L, 5));
        givenPolicies(policy("2026-08", 500_000L, 50_000L, 5));
        givenPayments(payment("2026-08", 200_000L));

        TenantCollectionResponse response =
                tenantCollectionReader(LocalDate.of(2026, 8, 20)).getTenantCollection(1L, 10L);

        assertThat(response.outstandingBillings()).singleElement().satisfies(billing -> {
            assertThat(billing.paidAmount()).isEqualTo(200_000L);
            assertThat(billing.remainingAmount()).isEqualTo(350_000L);
        });
        assertThat(response.outstandingAmount()).isEqualTo(350_000L);
    }

    @Test
    @DisplayName("귀속월을 넘겨 늦게 낸 납부도 그 회차에 반영해 연체로 다시 잡지 않는다")
    void latePaymentIsAppliedToItsBillingMonth() {
        givenTenant(tenant(LocalDate.of(2026, 7, 1), null, 500_000L, 0L, 5));
        givenPolicies(policy("2026-07", 500_000L, 0L, 5));
        // 7월 귀속을 8월 10일에 납부했다.
        givenPayments(
                PaymentFixture.builder()
                        .tenantId(10L)
                        .billingMonth(LocalDate.of(2026, 7, 1))
                        .paidAt(LocalDate.of(2026, 8, 10))
                        .amount(500_000L)
                        .build(),
                payment("2026-08", 500_000L));

        TenantCollectionResponse response =
                tenantCollectionReader(LocalDate.of(2026, 8, 20)).getTenantCollection(1L, 10L);

        assertThat(response.outstandingBillings()).isEmpty();
        assertThat(response.status()).isEqualTo(ExternalTenantCollectionStatus.PAID);
    }

    @Test
    @DisplayName("납부일이 계약 시작일보다 이른 시작월은 청구 회차로 만들지 않는다")
    void skipsStartMonthWhenBillingReferenceDateIsBeforeContract() {
        givenTenant(tenant(LocalDate.of(2026, 6, 15), null, 500_000L, 0L, 5));
        givenPolicies(policy("2026-06", 500_000L, 0L, 5));
        givenPayments();

        TenantCollectionResponse response =
                tenantCollectionReader(LocalDate.of(2026, 7, 20)).getTenantCollection(1L, 10L);

        assertThat(response.outstandingBillings())
                .extracting(TenantOutstandingBilling::billingMonth)
                .containsExactly("2026-07");
    }

    @Test
    @DisplayName("31일 납부일은 짧은 달의 말일로 보정해 연체 일수를 계산한다")
    void adjustsDay31ToEndOfMonth() {
        givenTenant(tenant(LocalDate.of(2026, 2, 1), null, 500_000L, 0L, 31));
        givenPolicies(policy("2026-02", 500_000L, 0L, 31));
        givenPayments();

        TenantCollectionResponse response =
                tenantCollectionReader(LocalDate.of(2026, 3, 1)).getTenantCollection(1L, 10L);

        assertThat(response.outstandingBillings()).singleElement().satisfies(billing -> {
            assertThat(billing.billingMonth()).isEqualTo("2026-02");
            assertThat(billing.paymentDueDate()).isEqualTo(LocalDate.of(2026, 2, 28));
            assertThat(billing.overdueDays()).isEqualTo(1);
        });
    }

    @Test
    @DisplayName("계약이 끝난 임차인에게 남은 연체도 조회 월 제약 없이 응답한다")
    void returnsRemainingOverdueAfterContractEnded() {
        // 같은 시점에 GET /v1/tenants/{id}/summary?billingMonth=2026-08은 계약 밖이라 422다.
        givenTenant(tenant(LocalDate.of(2026, 4, 1), LocalDate.of(2026, 5, 31), 500_000L, 0L, 5));
        givenPolicies(policy("2026-04", 500_000L, 0L, 5));
        givenPayments(payment("2026-04", 500_000L));

        TenantCollectionResponse response =
                tenantCollectionReader(LocalDate.of(2026, 8, 20)).getTenantCollection(1L, 10L);

        assertThat(response.status()).isEqualTo(ExternalTenantCollectionStatus.OVERDUE);
        assertThat(response.overdueAmount()).isEqualTo(500_000L);
        assertThat(response.outstandingBillings())
                .extracting(TenantOutstandingBilling::billingMonth)
                .containsExactly("2026-05");
    }

    @Test
    @DisplayName("계약이 끝나고 밀린 금액도 없으면 완납으로 본다")
    void returnsPaidWhenContractEndedWithoutOutstanding() {
        givenTenant(tenant(LocalDate.of(2026, 4, 1), LocalDate.of(2026, 5, 31), 500_000L, 0L, 5));
        givenPolicies(policy("2026-04", 500_000L, 0L, 5));
        givenPayments(payment("2026-04", 500_000L), payment("2026-05", 500_000L));

        TenantCollectionResponse response =
                tenantCollectionReader(LocalDate.of(2026, 8, 20)).getTenantCollection(1L, 10L);

        assertThat(response.status()).isEqualTo(ExternalTenantCollectionStatus.PAID);
        assertThat(response.outstandingBillings()).isEmpty();
    }

    @Test
    @DisplayName("납부 예정일 당일까지는 미정산으로 잡지 않는다")
    void doesNotTreatDueDateItselfAsOutstanding() {
        givenTenant(tenant(LocalDate.of(2026, 8, 1), null, 500_000L, 0L, 5));
        givenPolicies(policy("2026-08", 500_000L, 0L, 5));
        givenPayments();

        TenantCollectionResponse response =
                tenantCollectionReader(LocalDate.of(2026, 8, 5)).getTenantCollection(1L, 10L);

        assertThat(response.outstandingBillings()).isEmpty();
        assertThat(response.status()).isEqualTo(ExternalTenantCollectionStatus.SCHEDULED);
    }

    @Test
    @DisplayName("아직 시작하지 않은 계약은 완납이 아니라 납부 예정으로 본다")
    void futureContractIsScheduledNotPaid() {
        givenTenant(tenant(LocalDate.of(2026, 9, 1), null, 500_000L, 0L, 5));
        givenPolicies(policy("2026-09", 500_000L, 0L, 5));
        givenPayments();

        TenantCollectionResponse response =
                tenantCollectionReader(LocalDate.of(2026, 8, 20)).getTenantCollection(1L, 10L);

        assertThat(response.outstandingBillings()).isEmpty();
        assertThat(response.status()).isEqualTo(ExternalTenantCollectionStatus.SCHEDULED);
    }

    @Test
    @DisplayName("계약 시작일이 그 달 납부일보다 늦어 첫 회차가 없으면 납부 예정으로 본다")
    void contractStartedAfterPaymentDayIsScheduled() {
        givenTenant(tenant(LocalDate.of(2026, 8, 15), null, 500_000L, 0L, 5));
        givenPolicies(policy("2026-08", 500_000L, 0L, 5));
        givenPayments();

        TenantCollectionResponse response =
                tenantCollectionReader(LocalDate.of(2026, 8, 20)).getTenantCollection(1L, 10L);

        assertThat(response.outstandingBillings()).isEmpty();
        assertThat(response.status()).isEqualTo(ExternalTenantCollectionStatus.SCHEDULED);
    }

    @Test
    @DisplayName("미정산 총액은 연체와 미납의 합과 항상 같다")
    void outstandingAmountEqualsOverduePlusUnpaid() {
        givenTenant(tenant(LocalDate.of(2026, 6, 1), null, 500_000L, 0L, 5));
        givenPolicies(policy("2026-06", 500_000L, 0L, 5));
        givenPayments(payment("2026-07", 200_000L), payment("2026-08", 100_000L));

        TenantCollectionResponse response =
                tenantCollectionReader(LocalDate.of(2026, 8, 20)).getTenantCollection(1L, 10L);

        assertThat(response.outstandingAmount()).isEqualTo(response.overdueAmount() + response.unpaidAmount());
        assertThat(response.outstandingAmount())
                .isEqualTo(response.outstandingBillings().stream()
                        .mapToLong(TenantOutstandingBilling::remainingAmount)
                        .sum());
    }

    @Test
    @DisplayName("존재하지 않는 임차인은 조회할 수 없다")
    void rejectsMissingTenant() {
        given(tenantRepository.findByTenantIdAndDeletedAtIsNull(10L)).willReturn(Optional.empty());

        assertThatThrownBy(
                        () -> tenantCollectionReader(LocalDate.of(2026, 8, 20)).getTenantCollection(1L, 10L))
                .isInstanceOf(BusinessException.class)
                .hasFieldOrPropertyWithValue("errorCode", ErrorCode.TENANT_NOT_FOUND);
    }

    @Test
    @DisplayName("타인 소유 임차인은 조회할 수 없다")
    void rejectsForeignTenant() {
        givenTenant(tenant(LocalDate.of(2026, 6, 1), null, 500_000L, 0L, 5));

        assertThatThrownBy(
                        () -> tenantCollectionReader(LocalDate.of(2026, 8, 20)).getTenantCollection(2L, 10L))
                .isInstanceOf(BusinessException.class)
                .hasFieldOrPropertyWithValue("errorCode", ErrorCode.TENANT_FORBIDDEN);
    }

    private TenantCollectionReader tenantCollectionReader(LocalDate today) {
        Clock clock = Clock.fixed(today.atTime(LocalTime.NOON).atZone(SEOUL).toInstant(), SEOUL);
        return new TenantCollectionReader(
                tenantRepository,
                new TenantBillingDataLoader(billingPolicyRepository, paymentRepository),
                new OldestOutstandingBillingCalculator(new DefaultPaymentRuleEngine(new PaymentAllocationPolicy())),
                clock);
    }

    private void givenTenant(Tenant tenant) {
        given(tenantRepository.findByTenantIdAndDeletedAtIsNull(10L)).willReturn(Optional.of(tenant));
    }

    private void givenPolicies(TenantBillingPolicy... policies) {
        lenient()
                .when(billingPolicyRepository.findAllByTenantIdInAndDeletedAtIsNull(anyList()))
                .thenReturn(List.of(policies));
    }

    private void givenPayments(Payment... payments) {
        lenient()
                .when(paymentRepository.findAllByUserIdAndTenantIdInAndDeletedAtIsNull(eq(1L), anyList()))
                .thenReturn(List.of(payments));
    }

    private Tenant tenant(LocalDate startDate, LocalDate endDate, long rentPrice, long maintenanceFee, int paymentDay) {
        return TenantFixture.builder()
                .tenantId(10L)
                .userId(1L)
                .rentPrice(rentPrice)
                .maintenanceFee(maintenanceFee)
                .paymentDay(paymentDay)
                .startDate(startDate)
                .endDate(endDate)
                .build();
    }

    private Tenant postpaidTenant(LocalDate startDate) {
        return TenantFixture.builder()
                .tenantId(10L)
                .userId(1L)
                .rentPrice(500_000L)
                .paymentDay(5)
                .billingTiming(BillingTiming.POSTPAID)
                .startDate(startDate)
                .build();
    }

    private Payment payment(String billingMonth, long amount) {
        return PaymentFixture.builder()
                .tenantId(10L)
                .billingMonth(YearMonth.parse(billingMonth).atDay(1))
                .amount(amount)
                .build();
    }

    private TenantBillingPolicy policy(String effectiveFromMonth, long rentPrice, long maintenanceFee, int paymentDay) {
        return policy(effectiveFromMonth, rentPrice, maintenanceFee, paymentDay, BillingTiming.PREPAID);
    }

    private TenantBillingPolicy policy(
            String effectiveFromMonth,
            long rentPrice,
            long maintenanceFee,
            int paymentDay,
            BillingTiming billingTiming) {
        return TenantBillingPolicy.builder()
                .tenantId(10L)
                .effectiveFromMonth(YearMonth.parse(effectiveFromMonth).atDay(1))
                .rentPrice(rentPrice)
                .maintenanceFee(maintenanceFee)
                .paymentDay(paymentDay)
                .billingTiming(billingTiming)
                .build();
    }
}
