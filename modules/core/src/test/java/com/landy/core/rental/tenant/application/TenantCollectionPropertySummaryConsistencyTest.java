package com.landy.core.rental.tenant.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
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
import java.util.Map;
import java.util.Optional;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import com.landy.core.fixture.PaymentFixture;
import com.landy.core.fixture.PropertyFixture;
import com.landy.core.fixture.TenantFixture;
import com.landy.core.rental.payment.domain.entity.Payment;
import com.landy.core.rental.payment.implementation.PaymentAllocationPolicy;
import com.landy.core.rental.payment.implementation.calculation.DefaultPaymentRuleEngine;
import com.landy.core.rental.payment.infra.persistence.PaymentRepository;
import com.landy.core.rental.property.implementation.PropertySummaryCalculator;
import com.landy.core.rental.property.implementation.PropertySummaryReader;
import com.landy.core.rental.property.infra.persistence.PropertyRepository;
import com.landy.core.rental.room.implementation.RoomNameResolver;
import com.landy.core.rental.tenant.domain.entity.Tenant;
import com.landy.core.rental.tenant.domain.entity.TenantBillingPolicy;
import com.landy.core.rental.tenant.domain.type.BillingTiming;
import com.landy.core.rental.tenant.implementation.OldestOutstandingBillingCalculator;
import com.landy.core.rental.tenant.implementation.TenantBillingDataLoader;
import com.landy.core.rental.tenant.implementation.TenantCollectionReader;
import com.landy.core.rental.tenant.infra.persistence.TenantBillingPolicyRepository;
import com.landy.core.rental.tenant.infra.persistence.TenantRepository;
import com.landy.usecases.rental.property.application.dto.PropertySummaryResponse;
import com.landy.usecases.rental.property.application.dto.PropertyTenantSummary;
import com.landy.usecases.rental.tenant.application.dto.TenantCollectionResponse;
import com.landy.usecases.rental.tenant.application.type.ExternalTenantCollectionStatus;

/**
 * 임차인 상세의 수납 현황과 건물 요약의 임차인 행이 같은 사실을 말하는지 지킨다.
 *
 * <p>화면마다 다른 미납 금액이 보이던 문제가 계산 규칙이 두 벌이어서 생겼으므로, 두 응답의 상태·연체 금액·
 * 연체 일수가 어긋나면 실패하게 둔다.
 */
@ExtendWith(MockitoExtension.class)
class TenantCollectionPropertySummaryConsistencyTest {

    private static final ZoneId SEOUL = ZoneId.of("Asia/Seoul");
    private static final LocalDate TODAY = LocalDate.of(2026, 8, 20);

    @Mock
    private PropertyRepository propertyRepository;

    @Mock
    private TenantRepository tenantRepository;

    @Mock
    private TenantBillingPolicyRepository billingPolicyRepository;

    @Mock
    private PaymentRepository paymentRepository;

    @Mock
    private RoomNameResolver roomNameResolver;

    @Test
    @DisplayName("이월 연체가 있으면 두 응답 모두 같은 연체 금액과 연체 일수를 말한다")
    void agreesOnCarriedOverdue() {
        givenData(
                prepaidTenant(LocalDate.of(2026, 6, 1)), List.of(policy("2026-06", BillingTiming.PREPAID)), List.of());

        assertBothAgree(ExternalTenantCollectionStatus.OVERDUE);
    }

    @Test
    @DisplayName("당월만 미납이면 두 응답 모두 UNPAID이고 연체 금액이 0이다")
    void agreesOnCurrentMonthUnpaid() {
        givenData(
                prepaidTenant(LocalDate.of(2026, 8, 1)), List.of(policy("2026-08", BillingTiming.PREPAID)), List.of());

        assertBothAgree(ExternalTenantCollectionStatus.UNPAID);
    }

    @Test
    @DisplayName("완납이면 두 응답 모두 PAID이고 연체 일수를 내지 않는다")
    void agreesOnPaid() {
        givenData(
                prepaidTenant(LocalDate.of(2026, 8, 1)),
                List.of(policy("2026-08", BillingTiming.PREPAID)),
                List.of(payment("2026-08", 500_000L)));

        assertBothAgree(ExternalTenantCollectionStatus.PAID);
    }

    @Test
    @DisplayName("이월 연체와 당월 부분 납부가 겹쳐도 두 응답의 연체 금액이 같다")
    void agreesOnCarriedOverdueWithPartialCurrentMonthPayment() {
        givenData(
                prepaidTenant(LocalDate.of(2026, 6, 1)),
                List.of(policy("2026-06", BillingTiming.PREPAID)),
                List.of(payment("2026-08", 200_000L)));

        assertBothAgree(ExternalTenantCollectionStatus.OVERDUE);
    }

    @Test
    @DisplayName("후불의 직전 귀속월 미납도 다음 납부일 전에는 두 응답 모두 일반 미납이다")
    void agreesOnPostpaidPreviousMonth() {
        givenData(
                postpaidTenant(LocalDate.of(2026, 6, 1)),
                List.of(policy("2026-06", BillingTiming.POSTPAID)),
                List.of(payment("2026-06", 500_000L)));

        assertBothAgree(ExternalTenantCollectionStatus.UNPAID);
    }

    @Test
    @DisplayName("월말 납부가 달을 넘어 하루 밀려도 두 응답 모두 일반 미납과 같은 경과일이다")
    void agreesOnRecentMissedMonthEndPayment() {
        givenData(
                prepaidTenant(LocalDate.of(2026, 9, 1), 30),
                List.of(policy("2026-09", BillingTiming.PREPAID, 30)),
                List.of());

        assertBothAgree(LocalDate.of(2026, 10, 1), ExternalTenantCollectionStatus.UNPAID, 500_000L);
    }

    @Test
    @DisplayName("다음 납부일 당일에는 두 응답 모두 이전 미납과 당일 회차를 장기 연체에 포함한다")
    void agreesOnNextDueDateWithBothInstallmentsCollectible() {
        givenData(
                prepaidTenant(LocalDate.of(2026, 9, 1), 30),
                List.of(policy("2026-09", BillingTiming.PREPAID, 30)),
                List.of());

        assertBothAgree(LocalDate.of(2026, 10, 30), ExternalTenantCollectionStatus.OVERDUE, 1_000_000L);
    }

    @Test
    @DisplayName("다음 회차 완납 뒤에도 이전 회차는 두 응답 모두 다음 납부일부터 장기 연체다")
    void agreesOnSingleOldBillingWhenNextBillingAlreadyPaid() {
        givenData(
                prepaidTenant(LocalDate.of(2026, 9, 1), 30),
                List.of(policy("2026-09", BillingTiming.PREPAID, 30)),
                List.of(payment("2026-10", 500_000L)));

        assertBothAgree(LocalDate.of(2026, 10, 30), ExternalTenantCollectionStatus.OVERDUE, 500_000L);
    }

    @Test
    @DisplayName("후불의 다음 납부일 당일에는 이전 귀속월 도래 회차까지 두 응답의 연체 합계가 같다")
    void agreesOnPostpaidNextDueDateWithPriorServiceMonthDueToday() {
        givenData(
                postpaidTenant(LocalDate.of(2026, 6, 1)),
                List.of(policy("2026-06", BillingTiming.POSTPAID)),
                List.of(payment("2026-06", 500_000L)));

        assertBothAgree(LocalDate.of(2026, 9, 5), ExternalTenantCollectionStatus.OVERDUE, 1_000_000L);
    }

    private void assertBothAgree(ExternalTenantCollectionStatus expectedStatus) {
        assertBothAgree(TODAY, expectedStatus, null);
    }

    private void assertBothAgree(
            LocalDate today, ExternalTenantCollectionStatus expectedStatus, Long expectedOutstanding) {
        Clock clock = Clock.fixed(today.atTime(LocalTime.NOON).atZone(SEOUL).toInstant(), SEOUL);
        TenantBillingDataLoader loader = new TenantBillingDataLoader(billingPolicyRepository, paymentRepository);
        OldestOutstandingBillingCalculator calculator =
                new OldestOutstandingBillingCalculator(new DefaultPaymentRuleEngine(new PaymentAllocationPolicy()));

        TenantCollectionResponse collection =
                new TenantCollectionReader(tenantRepository, loader, calculator, clock).getTenantCollection(1L, 10L);
        PropertySummaryResponse summary = new PropertySummaryReader(
                        propertyRepository,
                        tenantRepository,
                        loader,
                        new PropertySummaryCalculator(calculator),
                        roomNameResolver,
                        clock)
                .getPropertySummary(1L, 1L, YearMonth.from(today));

        PropertyTenantSummary tenantRow = summary.tenants().stream().findFirst().orElseThrow();
        assertThat(collection.status()).isEqualTo(expectedStatus);
        assertThat(tenantRow.status()).isEqualTo(expectedStatus);
        assertThat(collection.overdueAmount()).isEqualTo(tenantRow.overdueAmount());
        assertThat(collection.outstandingAmount()).isEqualTo(tenantRow.outstandingAmount());
        assertThat(collection.overdueDays()).isEqualTo(tenantRow.overdueDays());
        assertThat(collection.outstandingAmount()).isEqualTo(summary.overdueAmount() + summary.unpaidAmount());
        if (expectedOutstanding != null) {
            assertThat(collection.outstandingAmount()).isEqualTo(expectedOutstanding);
        }
    }

    private void givenData(Tenant tenant, List<TenantBillingPolicy> policies, List<Payment> payments) {
        given(tenantRepository.findByTenantIdAndDeletedAtIsNull(10L)).willReturn(Optional.of(tenant));
        given(propertyRepository.findByPropertyIdAndDeletedAtIsNull(1L))
                .willReturn(Optional.of(PropertyFixture.builder().propertyId(1L).build()));
        given(tenantRepository.findAllByUserIdAndPropertyIdAndDeletedAtIsNullOrderByCreatedAtDesc(1L, 1L))
                .willReturn(List.of(tenant));
        given(billingPolicyRepository.findAllByTenantIdInAndDeletedAtIsNull(anyList()))
                .willReturn(policies);
        given(paymentRepository.findAllByUserIdAndTenantIdInAndDeletedAtIsNull(eq(1L), anyList()))
                .willReturn(payments);
        given(paymentRepository.findAllByUserIdAndTenantIdInAndBillingMonthBetweenAndDeletedAtIsNull(
                        eq(1L), anyList(), any(), any()))
                .willReturn(payments);
        lenient().when(roomNameResolver.resolveAll(anyList())).thenReturn(Map.of(1L, "101"));
    }

    private Tenant prepaidTenant(LocalDate startDate) {
        return prepaidTenant(startDate, 5);
    }

    private Tenant prepaidTenant(LocalDate startDate, int paymentDay) {
        return TenantFixture.builder()
                .tenantId(10L)
                .userId(1L)
                .rentPrice(500_000L)
                .paymentDay(paymentDay)
                .startDate(startDate)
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

    private TenantBillingPolicy policy(String effectiveFromMonth, BillingTiming billingTiming) {
        return policy(effectiveFromMonth, billingTiming, 5);
    }

    private TenantBillingPolicy policy(String effectiveFromMonth, BillingTiming billingTiming, int paymentDay) {
        return TenantBillingPolicy.builder()
                .tenantId(10L)
                .effectiveFromMonth(YearMonth.parse(effectiveFromMonth).atDay(1))
                .rentPrice(500_000L)
                .maintenanceFee(0L)
                .paymentDay(paymentDay)
                .billingTiming(billingTiming)
                .build();
    }
}
