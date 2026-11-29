package com.landy.core.rental.property.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;

import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.YearMonth;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import com.landy.core.fixture.PaymentFixture;
import com.landy.core.fixture.PropertyFixture;
import com.landy.core.fixture.TenantFixture;
import com.landy.core.rental.payment.domain.entity.Payment;
import com.landy.core.rental.payment.implementation.PaymentAllocationPolicy;
import com.landy.core.rental.payment.implementation.calculation.DefaultPaymentRuleEngine;
import com.landy.core.rental.payment.infra.persistence.PaymentRepository;
import com.landy.core.rental.property.domain.entity.Property;
import com.landy.core.rental.property.implementation.PropertySummaryCalculator;
import com.landy.core.rental.property.implementation.PropertySummaryReader;
import com.landy.core.rental.property.infra.persistence.PropertyRepository;
import com.landy.core.rental.room.implementation.RoomNameResolver;
import com.landy.core.rental.tenant.domain.entity.Tenant;
import com.landy.core.rental.tenant.domain.entity.TenantBillingPolicy;
import com.landy.core.rental.tenant.domain.type.BillingCycle;
import com.landy.core.rental.tenant.domain.type.BillingTiming;
import com.landy.core.rental.tenant.implementation.OldestOutstandingBillingCalculator;
import com.landy.core.rental.tenant.implementation.TenantBillingDataLoader;
import com.landy.core.rental.tenant.infra.persistence.TenantBillingPolicyRepository;
import com.landy.core.rental.tenant.infra.persistence.TenantRepository;
import com.landy.usecases.global.exception.BusinessException;
import com.landy.usecases.global.exception.ErrorCode;
import com.landy.usecases.rental.property.application.dto.PropertySummaryResponse;
import com.landy.usecases.rental.tenant.application.type.ExternalBillingTiming;
import com.landy.usecases.rental.tenant.application.type.ExternalTenantCollectionStatus;

@ExtendWith(MockitoExtension.class)
class PropertySummaryReaderTest {

    private static final ZoneId SEOUL = ZoneId.of("Asia/Seoul");

    @Mock
    private PropertyRepository propertyRepository;

    @Mock
    private TenantRepository tenantRepository;

    @Mock
    private PaymentRepository paymentRepository;

    @Mock
    private TenantBillingPolicyRepository tenantBillingPolicyRepository;

    @Mock
    private RoomNameResolver roomNameResolver;

    @BeforeEach
    void resolveFixtureRoomNames() {
        lenient().when(roomNameResolver.resolveAll(any())).thenReturn(Map.of(1L, "101"));
    }

    @Test
    @DisplayName("마지막 회차까지 완납한 계약은 청구 없는 종료월에도 완납 행으로 남는다")
    void fullyPaidTenantRemainsVisibleInFinalMonthWithoutCharge() {
        Tenant tenant = tenant(2953L, 290_000L, 0L, 15, LocalDate.of(2025, 11, 15), LocalDate.of(2026, 11, 14));
        List<Payment> payments = java.util.stream.IntStream.range(0, 12)
                .mapToObj(index -> {
                    YearMonth month = YearMonth.of(2025, 11).plusMonths(index);
                    return payment(
                            45006L + index,
                            2953L,
                            month.toString(),
                            month.atDay(15).toString(),
                            290_000L);
                })
                .toList();
        givenCollectionData(List.of(tenant), payments);

        PropertySummaryResponse response =
                propertySummaryReader(LocalDate.of(2026, 11, 8)).getPropertySummary(1L, 1L, YearMonth.of(2026, 11));

        assertThat(response.tenants()).singleElement().satisfies(summary -> {
            assertThat(summary.tenantId()).isEqualTo(2953L);
            assertThat(summary.status()).isEqualTo(ExternalTenantCollectionStatus.PAID);
            assertThat(summary.totalMonthlyCharge()).isZero();
            assertThat(summary.paymentDueDate()).isNull();
            assertThat(summary.outstandingAmount()).isZero();
        });
        assertThat(response.totalAmount()).isZero();
        assertThat(response.paidAmount()).isZero();
        assertInvariant(response);
    }

    @Test
    @DisplayName("현재 월은 납부 완료, 미납, 납부 예정과 이전 월 이월 연체를 금액으로 집계한다")
    void currentMonthSeparatesAmountsAndCarriesPreviousOverdue() {
        LocalDate today = LocalDate.of(2026, 7, 10);
        Tenant paidTenant = tenant(10L, 400_000L, 10_000_000L, 5, LocalDate.of(2026, 6, 1), null);
        Tenant unpaidTenant = tenant(11L, 600_000L, 20_000_000L, 5, LocalDate.of(2026, 7, 1), null);
        Tenant scheduledTenant = tenant(12L, 800_000L, 30_000_000L, 20, LocalDate.of(2026, 7, 1), null);
        givenCollectionData(
                List.of(paidTenant, unpaidTenant, scheduledTenant),
                List.of(
                        payment(101L, 10L, "2026-06", "2026-06-10", 200_000L),
                        payment(102L, 10L, "2026-07", "2026-07-08", 400_000L)));

        PropertySummaryResponse response =
                propertySummaryReader(today).getPropertySummary(1L, 1L, YearMonth.of(2026, 7));

        assertThat(response.propertyId()).isEqualTo(1L);
        assertThat(response.billingMonth()).isEqualTo("2026-07");
        assertThat(response.calculatedAt()).isEqualTo(LocalDateTime.of(today, LocalTime.NOON));
        assertThat(response.depositTotalAmount()).isEqualTo(60_000_000L);
        assertThat(response.paidAmount()).isEqualTo(400_000L);
        assertThat(response.unpaidAmount()).isEqualTo(600_000L);
        assertThat(response.scheduledAmount()).isEqualTo(800_000L);
        assertThat(response.overdueAmount()).isEqualTo(200_000L);
        assertThat(response.totalAmount()).isEqualTo(2_000_000L);
        assertThat(response.tenants()).hasSize(3);

        var paidTenantSummary = response.tenants().get(0);
        assertThat(paidTenantSummary.tenantId()).isEqualTo(10L);
        assertThat(paidTenantSummary.propertyId()).isEqualTo(1L);
        assertThat(paidTenantSummary.roomNumber()).isEqualTo("101");
        assertThat(paidTenantSummary.name()).isEqualTo("홍길동");
        assertThat(paidTenantSummary.status()).isEqualTo(ExternalTenantCollectionStatus.OVERDUE);
        assertThat(paidTenantSummary.overdueAmount()).isEqualTo(200_000L);
        assertThat(paidTenantSummary.paymentDay()).isEqualTo(5);
        assertThat(paidTenantSummary.rentAmount()).isEqualTo(400_000L);

        assertThat(response.tenants().get(1).status()).isEqualTo(ExternalTenantCollectionStatus.UNPAID);
        assertThat(response.tenants().get(1).overdueAmount()).isZero();
        assertThat(response.tenants().get(2).status()).isEqualTo(ExternalTenantCollectionStatus.SCHEDULED);
        assertThat(response.tenants().get(2).overdueAmount()).isZero();
        assertThat(response.tenants())
                .extracting(summary -> summary.overdueAmount())
                .containsExactly(200_000L, 0L, 0L);
        assertInvariant(response);

        verify(tenantRepository).findAllByUserIdAndPropertyIdAndDeletedAtIsNullOrderByCreatedAtDesc(1L, 1L);
        verifyNoMoreInteractions(tenantRepository);
        verify(paymentRepository)
                .findAllByUserIdAndTenantIdInAndBillingMonthBetweenAndDeletedAtIsNull(
                        1L, List.of(10L, 11L, 12L), LocalDate.of(2026, 6, 1), LocalDate.of(2026, 7, 1));
        verifyNoMoreInteractions(paymentRepository);
    }

    @Test
    @DisplayName("이월 연체가 있고 현재 월 납부일이 지나면 현재 월 잔액까지 연체로 합산한다")
    void currentPastDueAmountJoinsCarriedOverdue() {
        Tenant tenant = tenant(10L, 480_000L, 10_000_000L, 2, LocalDate.of(2026, 6, 1), null);
        givenCollectionData(List.of(tenant), List.of());

        PropertySummaryResponse response =
                propertySummaryReader(LocalDate.of(2026, 7, 19)).getPropertySummary(1L, 1L, YearMonth.of(2026, 7));

        assertThat(response.paidAmount()).isZero();
        assertThat(response.unpaidAmount()).isZero();
        assertThat(response.scheduledAmount()).isZero();
        assertThat(response.overdueAmount()).isEqualTo(960_000L);
        assertThat(response.totalAmount()).isEqualTo(960_000L);
        assertThat(response.tenants()).singleElement().satisfies(summary -> {
            assertThat(summary.status()).isEqualTo(ExternalTenantCollectionStatus.OVERDUE);
            assertThat(summary.overdueAmount()).isEqualTo(960_000L);
        });
        assertInvariant(response);
    }

    @Test
    @DisplayName("이월 연체가 있는 현재 월에 부분 납부하면 남은 잔액만 연체로 합산한다")
    void currentPartialPaymentAddsOnlyRemainingAmountToOverdue() {
        Tenant tenant = tenant(10L, 480_000L, 10_000_000L, 2, LocalDate.of(2026, 6, 1), null);
        Payment julyPartialPayment = payment(101L, 10L, "2026-07", "2026-07-10", 180_000L);
        givenCollectionData(List.of(tenant), List.of(julyPartialPayment));

        PropertySummaryResponse response =
                propertySummaryReader(LocalDate.of(2026, 7, 19)).getPropertySummary(1L, 1L, YearMonth.of(2026, 7));

        assertThat(response.paidAmount()).isEqualTo(180_000L);
        assertThat(response.unpaidAmount()).isZero();
        assertThat(response.scheduledAmount()).isZero();
        assertThat(response.overdueAmount()).isEqualTo(780_000L);
        assertThat(response.totalAmount()).isEqualTo(960_000L);
        assertThat(response.tenants()).singleElement().satisfies(summary -> {
            assertThat(summary.status()).isEqualTo(ExternalTenantCollectionStatus.OVERDUE);
            assertThat(summary.overdueAmount()).isEqualTo(780_000L);
        });
        assertInvariant(response);
    }

    @Test
    @DisplayName("다음 납부일 당일부터 이전 미납과 당일 회차를 모두 장기 연체로 합산한다")
    void currentDueDateIncludesCurrentAmountWithCarriedOverdue() {
        Tenant tenant = tenant(10L, 480_000L, 10_000_000L, 2, LocalDate.of(2026, 6, 1), null);
        givenCollectionData(List.of(tenant), List.of());

        PropertySummaryResponse response =
                propertySummaryReader(LocalDate.of(2026, 7, 2)).getPropertySummary(1L, 1L, YearMonth.of(2026, 7));

        assertThat(response.paidAmount()).isZero();
        assertThat(response.unpaidAmount()).isZero();
        assertThat(response.scheduledAmount()).isZero();
        assertThat(response.overdueAmount()).isEqualTo(960_000L);
        assertThat(response.totalAmount()).isEqualTo(960_000L);
        assertThat(response.tenants()).singleElement().satisfies(summary -> {
            assertThat(summary.status()).isEqualTo(ExternalTenantCollectionStatus.OVERDUE);
            assertThat(summary.overdueAmount()).isEqualTo(960_000L);
        });
        assertInvariant(response);
    }

    @Test
    @DisplayName("이월 연체가 없으면 납부일이 지난 현재 월 잔액을 미납으로 유지한다")
    void currentPastDueAmountRemainsUnpaidWithoutCarriedOverdue() {
        Tenant tenant = tenant(10L, 480_000L, 10_000_000L, 2, LocalDate.of(2026, 7, 1), null);
        givenCollectionData(List.of(tenant), List.of());

        PropertySummaryResponse response =
                propertySummaryReader(LocalDate.of(2026, 7, 19)).getPropertySummary(1L, 1L, YearMonth.of(2026, 7));

        assertThat(response.paidAmount()).isZero();
        assertThat(response.unpaidAmount()).isEqualTo(480_000L);
        assertThat(response.scheduledAmount()).isZero();
        assertThat(response.overdueAmount()).isZero();
        assertThat(response.totalAmount()).isEqualTo(480_000L);
        assertThat(response.tenants()).singleElement().satisfies(summary -> {
            assertThat(summary.status()).isEqualTo(ExternalTenantCollectionStatus.UNPAID);
            assertThat(summary.overdueAmount()).isZero();
            assertThat(summary.overdueDays()).isEqualTo(17);
        });
        assertInvariant(response);
    }

    @Test
    @DisplayName("현재 월 납부일 당일은 경과 일수가 없고 다음 날부터 하루 미납으로 계산한다")
    void currentDueDateStartsElapsedDaysOnFollowingDay() {
        Tenant tenant = tenant(10L, 480_000L, 10_000_000L, 2, LocalDate.of(2026, 7, 1), null);
        givenCollectionData(List.of(tenant), List.of());

        PropertySummaryResponse dueDate =
                propertySummaryReader(LocalDate.of(2026, 7, 2)).getPropertySummary(1L, 1L, YearMonth.of(2026, 7));
        PropertySummaryResponse followingDay =
                propertySummaryReader(LocalDate.of(2026, 7, 3)).getPropertySummary(1L, 1L, YearMonth.of(2026, 7));

        assertThat(dueDate.tenants()).singleElement().satisfies(summary -> {
            assertThat(summary.status()).isEqualTo(ExternalTenantCollectionStatus.SCHEDULED);
            assertThat(summary.overdueDays()).isNull();
        });
        assertThat(followingDay.tenants()).singleElement().satisfies(summary -> {
            assertThat(summary.status()).isEqualTo(ExternalTenantCollectionStatus.UNPAID);
            assertThat(summary.overdueDays()).isEqualTo(1);
        });
    }

    @Test
    @DisplayName("이월 연체는 가장 오래된 미정산 월에 적용된 납부일부터 계산한다")
    void carriedOverdueUsesOldestOutstandingHistoricalPaymentDay() {
        Tenant tenant = tenant(10L, 480_000L, 10_000_000L, 5, LocalDate.of(2026, 6, 1), null);
        givenCollectionData(List.of(tenant), List.of());
        given(tenantBillingPolicyRepository.findAllByTenantIdInAndDeletedAtIsNull(List.of(10L)))
                .willReturn(List.of(
                        billingPolicy(tenant, YearMonth.of(2026, 6), 25),
                        billingPolicy(tenant, YearMonth.of(2026, 7), 5)));

        PropertySummaryResponse response =
                propertySummaryReader(LocalDate.of(2026, 7, 20)).getPropertySummary(1L, 1L, YearMonth.of(2026, 7));

        assertThat(response.tenants()).singleElement().satisfies(summary -> {
            assertThat(summary.status()).isEqualTo(ExternalTenantCollectionStatus.OVERDUE);
            assertThat(summary.paymentDay()).isEqualTo(5);
            assertThat(summary.overdueDays()).isEqualTo(25);
        });
    }

    @Test
    @DisplayName("과거 월 연체 일수는 선택 월 말일이 아니라 조회 시점까지 계산한다")
    void historicalSummaryUsesTodayForOverdueDays() {
        Tenant tenant = tenant(10L, 1_000_000L, 10_000_000L, 5, LocalDate.of(2026, 6, 1), null);
        givenCollectionData(List.of(tenant), List.of());

        PropertySummaryResponse response =
                propertySummaryReader(LocalDate.of(2026, 7, 10)).getPropertySummary(1L, 1L, YearMonth.of(2026, 6));

        assertThat(response.tenants()).singleElement().satisfies(summary -> {
            assertThat(summary.status()).isEqualTo(ExternalTenantCollectionStatus.OVERDUE);
            assertThat(summary.overdueDays()).isEqualTo(35);
        });
    }

    @Test
    @DisplayName("현재 월 말일까지 선택 월 미정산액을 연체가 아닌 미납으로 유지한다")
    void currentMonthEndKeepsSelectedAmountUnpaid() {
        Tenant tenant = tenant(10L, 1_000_000L, 10_000_000L, 5, LocalDate.of(2026, 7, 1), null);
        givenCollectionData(List.of(tenant), List.of());

        PropertySummaryResponse response =
                propertySummaryReader(LocalDate.of(2026, 7, 31)).getPropertySummary(1L, 1L, YearMonth.of(2026, 7));

        assertThat(response.unpaidAmount()).isEqualTo(1_000_000L);
        assertThat(response.overdueAmount()).isZero();
        assertInvariant(response);
    }

    @Test
    @DisplayName("과거 월을 조회해도 다음 납부일 전까지 그 회차를 일반 미납으로 표시한다")
    void pastMonthRemainsUnpaidUntilNextDueDate() {
        Tenant tenant = tenant(10L, 1_000_000L, 10_000_000L, 5, LocalDate.of(2026, 7, 1), null);
        givenCollectionData(List.of(tenant), List.of());

        PropertySummaryResponse response =
                propertySummaryReader(LocalDate.of(2026, 8, 1)).getPropertySummary(1L, 1L, YearMonth.of(2026, 7));

        assertThat(response.paidAmount()).isZero();
        assertThat(response.unpaidAmount()).isEqualTo(1_000_000L);
        assertThat(response.scheduledAmount()).isZero();
        assertThat(response.overdueAmount()).isZero();
        assertThat(response.totalAmount()).isEqualTo(1_000_000L);
    }

    @Test
    @DisplayName("월말 납부가 하루 밀려 달을 넘어도 이전 미납과 선택월 예정액을 구분한다")
    void monthTurnoverKeepsRecentPreviousBillingUnpaid() {
        Tenant tenant = tenant(10L, 500_000L, 10_000_000L, 30, LocalDate.of(2026, 9, 1), null);
        givenCollectionData(List.of(tenant), List.of());

        PropertySummaryResponse response =
                propertySummaryReader(LocalDate.of(2026, 10, 1)).getPropertySummary(1L, 1L, YearMonth.of(2026, 10));

        assertThat(response.unpaidAmount()).isEqualTo(500_000L);
        assertThat(response.scheduledAmount()).isEqualTo(500_000L);
        assertThat(response.overdueAmount()).isZero();
        assertThat(response.tenants()).singleElement().satisfies(item -> {
            assertThat(item.status()).isEqualTo(ExternalTenantCollectionStatus.UNPAID);
            assertThat(item.overdueDays()).isEqualTo(1);
        });
        assertInvariant(response);
    }

    @Test
    @DisplayName("선택월을 완납해도 이전 미납 하나가 남아 있으면 완납으로 표시하지 않는다")
    void paidSelectedMonthDoesNotHidePreviousSingleUnpaidBilling() {
        Tenant tenant = tenant(10L, 500_000L, 10_000_000L, 30, LocalDate.of(2026, 9, 1), null);
        givenCollectionData(List.of(tenant), List.of(payment(101L, 10L, "2026-10", "2026-10-01", 500_000L)));

        PropertySummaryResponse response =
                propertySummaryReader(LocalDate.of(2026, 10, 1)).getPropertySummary(1L, 1L, YearMonth.of(2026, 10));

        assertThat(response.paidAmount()).isEqualTo(500_000L);
        assertThat(response.unpaidAmount()).isEqualTo(500_000L);
        assertThat(response.overdueAmount()).isZero();
        assertThat(response.tenants()).singleElement().satisfies(item -> {
            assertThat(item.status()).isEqualTo(ExternalTenantCollectionStatus.UNPAID);
            assertThat(item.overdueDays()).isEqualTo(1);
        });
        assertInvariant(response);
    }

    @Test
    @DisplayName("다음 회차를 완납해도 다음 납부일 당일부터 이전 회차는 장기 연체다")
    void previousBillingBecomesOverdueEvenWhenSelectedMonthIsPaid() {
        Tenant tenant = tenant(10L, 500_000L, 10_000_000L, 30, LocalDate.of(2026, 9, 1), null);
        givenCollectionData(List.of(tenant), List.of(payment(101L, 10L, "2026-10", "2026-10-01", 500_000L)));

        PropertySummaryResponse response =
                propertySummaryReader(LocalDate.of(2026, 10, 30)).getPropertySummary(1L, 1L, YearMonth.of(2026, 10));

        assertThat(response.overdueAmount()).isEqualTo(500_000L);
        assertThat(response.unpaidAmount()).isZero();
        assertThat(response.tenants()).singleElement().satisfies(item -> {
            assertThat(item.status()).isEqualTo(ExternalTenantCollectionStatus.OVERDUE);
            assertThat(item.overdueDays()).isEqualTo(30);
        });
        assertInvariant(response);
    }

    @Test
    @DisplayName("종료 계약의 최근 마지막 미납은 선택월 청구가 없어도 일반 미납 행으로 남긴다")
    void includesEndedTenantWithRecentSingleUnpaidBilling() {
        Tenant tenant = tenant(10L, 500_000L, 10_000_000L, 30, LocalDate.of(2026, 9, 1), LocalDate.of(2026, 9, 30));
        givenCollectionData(List.of(tenant), List.of());

        PropertySummaryResponse response =
                propertySummaryReader(LocalDate.of(2026, 10, 1)).getPropertySummary(1L, 1L, YearMonth.of(2026, 10));

        assertThat(response.depositTotalAmount()).isZero();
        assertThat(response.unpaidAmount()).isEqualTo(500_000L);
        assertThat(response.overdueAmount()).isZero();
        assertThat(response.tenants()).singleElement().satisfies(item -> {
            assertThat(item.totalMonthlyCharge()).isZero();
            assertThat(item.status()).isEqualTo(ExternalTenantCollectionStatus.UNPAID);
            assertThat(item.overdueDays()).isEqualTo(1);
        });
        assertInvariant(response);
    }

    @Test
    @DisplayName("과거 귀속월도 다음 월에 변경한 납부일 당일부터 장기 연체로 판정한다")
    void historicalBillingUsesNextPolicyPaymentDayForOverdueBoundary() {
        Tenant tenant = tenant(10L, 500_000L, 10_000_000L, 30, LocalDate.of(2026, 9, 1), null);
        givenCollectionData(List.of(tenant), List.of());
        given(tenantBillingPolicyRepository.findAllByTenantIdInAndDeletedAtIsNull(List.of(10L)))
                .willReturn(List.of(
                        billingPolicy(tenant, YearMonth.of(2026, 9), 30),
                        billingPolicy(tenant, YearMonth.of(2026, 10), 5)));

        PropertySummaryResponse before =
                propertySummaryReader(LocalDate.of(2026, 10, 4)).getPropertySummary(1L, 1L, YearMonth.of(2026, 9));
        PropertySummaryResponse onNextDueDate =
                propertySummaryReader(LocalDate.of(2026, 10, 5)).getPropertySummary(1L, 1L, YearMonth.of(2026, 9));

        assertThat(before.unpaidAmount()).isEqualTo(500_000L);
        assertThat(before.overdueAmount()).isZero();
        assertThat(onNextDueDate.overdueAmount()).isEqualTo(500_000L);
        assertThat(onNextDueDate.unpaidAmount()).isZero();
        assertInvariant(before);
        assertInvariant(onNextDueDate);
    }

    @Test
    @DisplayName("월말 뒤에 지연 납부한 금액도 청구 월 기준으로 납부 완료 처리한다")
    void historicalSummaryReflectsLatePaymentByBillingMonth() {
        Tenant tenant = tenant(10L, 1_000_000L, 10_000_000L, 20, LocalDate.of(2026, 7, 1), null);
        Payment latePayment = payment(101L, 10L, "2026-07", "2026-08-01", 1_000_000L);
        givenCollectionData(List.of(tenant), List.of(latePayment));

        PropertySummaryResponse response =
                propertySummaryReader(LocalDate.of(2026, 8, 10)).getPropertySummary(1L, 1L, YearMonth.of(2026, 7));

        assertThat(response.paidAmount()).isEqualTo(1_000_000L);
        assertThat(response.overdueAmount()).isZero();
        assertThat(response.tenants()).singleElement().satisfies(summary -> {
            assertThat(summary.status()).isEqualTo(ExternalTenantCollectionStatus.PAID);
            assertThat(summary.overdueDays()).isNull();
        });
    }

    @Test
    @DisplayName("지난 달을 조회해도 지연 납부한 이월 청구 월은 연체로 잡지 않는다")
    void pastMonthSummaryExcludesLatelySettledCarriedMonths() {
        Tenant tenant = tenant(10L, 1_000_000L, 0L, 17, LocalDate.of(2026, 4, 8), LocalDate.of(2026, 10, 7));
        List<Payment> payments = List.of(
                payment(101L, 10L, "2026-04", "2026-08-06", 1_000_000L),
                payment(102L, 10L, "2026-05", "2026-08-06", 1_000_000L),
                payment(103L, 10L, "2026-06", "2026-06-17", 1_000_000L),
                payment(104L, 10L, "2026-07", "2026-07-17", 1_000_000L));
        givenCollectionData(List.of(tenant), payments);

        PropertySummaryResponse response =
                propertySummaryReader(LocalDate.of(2026, 8, 6)).getPropertySummary(1L, 1L, YearMonth.of(2026, 7));

        assertThat(response.paidAmount()).isEqualTo(1_000_000L);
        assertThat(response.overdueAmount()).isZero();
        assertThat(response.tenants()).singleElement().satisfies(summary -> {
            assertThat(summary.status()).isEqualTo(ExternalTenantCollectionStatus.PAID);
            assertThat(summary.overdueDays()).isNull();
        });
    }

    @Test
    @DisplayName("이전 월 지연 납부가 조회일 전에 완료되면 현재 월 이월 연체에서 제외한다")
    void currentSummarySettlesPreviousMonthWithLatePayment() {
        Tenant tenant = tenant(10L, 1_000_000L, 10_000_000L, 20, LocalDate.of(2026, 7, 1), null);
        Payment latePayment = payment(101L, 10L, "2026-07", "2026-08-01", 1_000_000L);
        givenCollectionData(List.of(tenant), List.of(latePayment));

        PropertySummaryResponse response =
                propertySummaryReader(LocalDate.of(2026, 8, 10)).getPropertySummary(1L, 1L, YearMonth.of(2026, 8));

        assertThat(response.overdueAmount()).isZero();
        assertThat(response.scheduledAmount()).isEqualTo(1_000_000L);
        assertThat(response.totalAmount()).isEqualTo(1_000_000L);
        assertThat(response.tenants()).singleElement().satisfies(summary -> {
            assertThat(summary.status()).isEqualTo(ExternalTenantCollectionStatus.SCHEDULED);
            assertThat(summary.overdueAmount()).isZero();
        });
    }

    @Test
    @DisplayName("미래 월은 현재 월 미정산액을 이월하지 않고 그 이전 미정산액만 연체로 표시한다")
    void futureSummaryDoesNotPrematurelyCarryCurrentMonth() {
        Tenant tenant = tenant(10L, 1_000_000L, 10_000_000L, 5, LocalDate.of(2026, 6, 1), null);
        givenCollectionData(List.of(tenant), List.of());

        PropertySummaryResponse response =
                propertySummaryReader(LocalDate.of(2026, 7, 10)).getPropertySummary(1L, 1L, YearMonth.of(2026, 8));

        assertThat(response.overdueAmount()).isEqualTo(1_000_000L);
        assertThat(response.scheduledAmount()).isEqualTo(1_000_000L);
        assertThat(response.totalAmount()).isEqualTo(2_000_000L);
        assertThat(response.tenants()).singleElement().satisfies(summary -> {
            assertThat(summary.status()).isEqualTo(ExternalTenantCollectionStatus.OVERDUE);
            assertThat(summary.overdueAmount()).isEqualTo(1_000_000L);
            assertThat(summary.rentAmount()).isEqualTo(1_000_000L);
        });
    }

    @Test
    @DisplayName("계약 기간 밖의 선택 월은 월세와 보증금에서 제외한다")
    void excludesTenantsOutsideSelectedContractMonth() {
        Tenant activeTenant = tenant(10L, 400_000L, 10_000_000L, 20, LocalDate.of(2026, 7, 1), null);
        Tenant futureTenant = tenant(11L, 500_000L, 20_000_000L, 5, LocalDate.of(2026, 8, 1), null);
        Tenant endedTenant = tenant(12L, 600_000L, 30_000_000L, 5, LocalDate.of(2026, 6, 1), LocalDate.of(2026, 6, 30));
        Payment endedPayment = payment(101L, 12L, "2026-06", "2026-06-05", 600_000L);
        givenCollectionData(List.of(activeTenant, futureTenant, endedTenant), List.of(endedPayment));

        PropertySummaryResponse response =
                propertySummaryReader(LocalDate.of(2026, 7, 10)).getPropertySummary(1L, 1L, YearMonth.of(2026, 7));

        assertThat(response.depositTotalAmount()).isEqualTo(10_000_000L);
        assertThat(response.scheduledAmount()).isEqualTo(400_000L);
        assertThat(response.overdueAmount()).isZero();
        assertThat(response.totalAmount()).isEqualTo(400_000L);
        assertThat(response.tenants()).extracting(summary -> summary.tenantId()).containsExactly(10L);
    }

    @Test
    @DisplayName("선택 월에 청구되지 않는 임차인은 이월 연체가 있을 때만 행에 포함한다")
    void includesNonBillableTenantOnlyWhenOverdueRemains() {
        Tenant futureTenant = tenant(10L, 500_000L, 20_000_000L, 5, LocalDate.of(2026, 8, 1), null);
        Tenant settledEndedTenant =
                tenant(11L, 600_000L, 30_000_000L, 5, LocalDate.of(2026, 6, 1), LocalDate.of(2026, 6, 30));
        Tenant overdueEndedTenant =
                tenant(12L, 700_000L, 40_000_000L, 5, LocalDate.of(2026, 6, 1), LocalDate.of(2026, 6, 30));
        givenCollectionData(
                List.of(futureTenant, settledEndedTenant, overdueEndedTenant),
                List.of(
                        payment(101L, 11L, "2026-06", "2026-06-05", 600_000L),
                        payment(102L, 12L, "2026-06", "2026-06-05", 200_000L)));

        PropertySummaryResponse response =
                propertySummaryReader(LocalDate.of(2026, 7, 10)).getPropertySummary(1L, 1L, YearMonth.of(2026, 7));

        assertThat(response.overdueAmount()).isEqualTo(500_000L);
        assertThat(response.tenants()).singleElement().satisfies(summary -> {
            assertThat(summary.tenantId()).isEqualTo(12L);
            assertThat(summary.status()).isEqualTo(ExternalTenantCollectionStatus.OVERDUE);
            assertThat(summary.overdueAmount()).isEqualTo(500_000L);
            assertThat(summary.rentAmount()).isEqualTo(700_000L);
        });
    }

    @Test
    @DisplayName("같은 달에 교체된 두 계약은 각 납부일이 계약 안에 있으면 모두 월 수납에 포함한다")
    void includesSameMonthTurnoverWhenEachDueDateIsInsideItsContract() {
        Tenant previousTenant =
                tenant(10L, 400_000L, 10_000_000L, 10, LocalDate.of(2026, 3, 1), LocalDate.of(2026, 3, 15));
        Tenant nextTenant =
                tenant(11L, 500_000L, 20_000_000L, 25, LocalDate.of(2026, 3, 22), LocalDate.of(2026, 7, 31));
        givenCollectionData(List.of(previousTenant, nextTenant), List.of());

        PropertySummaryResponse response =
                propertySummaryReader(LocalDate.of(2026, 4, 1)).getPropertySummary(1L, 1L, YearMonth.of(2026, 3));

        // 과거 월 기준 시점은 월말(3/31): 3/15 종료한 이전 세입자 보증금은 제외하고 재직 중인 세입자만 합산한다.
        assertThat(response.depositTotalAmount()).isEqualTo(20_000_000L);
        assertThat(response.paidAmount()).isZero();
        assertThat(response.unpaidAmount()).isEqualTo(900_000L);
        assertThat(response.overdueAmount()).isZero();
        assertThat(response.totalAmount()).isEqualTo(900_000L);
        assertInvariant(response);
    }

    @Test
    @DisplayName("보정 납부일이 계약 밖이면 월세와 이월 연체만 제외하고 계약 보증금은 유지한다")
    void excludesBillingMonthWhoseEffectiveDueDateIsOutsideContract() {
        Tenant previousTenant =
                tenant(10L, 400_000L, 10_000_000L, 20, LocalDate.of(2026, 3, 1), LocalDate.of(2026, 3, 15));
        Tenant nextTenant =
                tenant(11L, 500_000L, 20_000_000L, 10, LocalDate.of(2026, 3, 22), LocalDate.of(2026, 7, 31));
        givenCollectionData(List.of(previousTenant, nextTenant), List.of());

        PropertySummaryResponse march =
                propertySummaryReader(LocalDate.of(2026, 4, 1)).getPropertySummary(1L, 1L, YearMonth.of(2026, 3));
        PropertySummaryResponse april =
                propertySummaryReader(LocalDate.of(2026, 4, 10)).getPropertySummary(1L, 1L, YearMonth.of(2026, 4));

        // 과거 월(3월) 기준 시점은 월말(3/31)이라 3/15 종료 세입자는 제외 → 재직 중인 다음 세입자만 20M.
        assertThat(march.depositTotalAmount()).isEqualTo(20_000_000L);
        assertThat(march.totalAmount()).isZero();
        assertThat(march.overdueAmount()).isZero();
        assertThat(april.depositTotalAmount()).isEqualTo(20_000_000L);
        assertThat(april.scheduledAmount()).isEqualTo(500_000L);
        assertThat(april.overdueAmount()).isZero();
        assertThat(april.totalAmount()).isEqualTo(500_000L);
    }

    @Test
    @DisplayName("보증금 합계는 기준 시점에 실제 계약 중인 세입자만 합산한다")
    void depositTotalCountsOnlyTenantsInContractAtSnapshotDate() {
        // 상시 재직 세입자 보증금 합 500만, 3/15 퇴거(마지막 계약일 3/14) 300만, 3/17 입주 200만.
        Tenant baselineTenant = tenant(12L, 400_000L, 5_000_000L, 5, LocalDate.of(2026, 1, 1), null);
        Tenant leavingTenant =
                tenant(10L, 400_000L, 3_000_000L, 5, LocalDate.of(2026, 3, 1), LocalDate.of(2026, 3, 14));
        Tenant enteringTenant =
                tenant(11L, 400_000L, 2_000_000L, 5, LocalDate.of(2026, 3, 17), LocalDate.of(2026, 7, 31));
        givenCollectionData(List.of(baselineTenant, leavingTenant, enteringTenant), List.of());

        long depositOn14 = propertySummaryReader(LocalDate.of(2026, 3, 14))
                .getPropertySummary(1L, 1L, YearMonth.of(2026, 3))
                .depositTotalAmount();
        long depositOn15 = propertySummaryReader(LocalDate.of(2026, 3, 15))
                .getPropertySummary(1L, 1L, YearMonth.of(2026, 3))
                .depositTotalAmount();
        long depositOn16 = propertySummaryReader(LocalDate.of(2026, 3, 16))
                .getPropertySummary(1L, 1L, YearMonth.of(2026, 3))
                .depositTotalAmount();
        long depositOn17 = propertySummaryReader(LocalDate.of(2026, 3, 17))
                .getPropertySummary(1L, 1L, YearMonth.of(2026, 3))
                .depositTotalAmount();

        assertThat(depositOn14).isEqualTo(8_000_000L);
        assertThat(depositOn15).isEqualTo(5_000_000L);
        assertThat(depositOn16).isEqualTo(5_000_000L);
        assertThat(depositOn17).isEqualTo(7_000_000L);
    }

    @Test
    @DisplayName("선택 월 초과 납부액은 월세까지만 납부 완료와 총액에 포함한다")
    void capsOverpaymentAtRentAmount() {
        Tenant tenant = tenant(10L, 1_000_000L, 10_000_000L, 5, LocalDate.of(2026, 7, 1), null);
        Payment overpayment = payment(101L, 10L, "2026-07", "2026-07-05", 1_300_000L);
        givenCollectionData(List.of(tenant), List.of(overpayment));

        PropertySummaryResponse response =
                propertySummaryReader(LocalDate.of(2026, 7, 10)).getPropertySummary(1L, 1L, YearMonth.of(2026, 7));

        assertThat(response.paidAmount()).isEqualTo(1_000_000L);
        assertThat(response.totalAmount()).isEqualTo(1_000_000L);
        assertThat(response.unpaidAmount()).isZero();
        assertThat(response.tenants()).singleElement().satisfies(summary -> {
            assertThat(summary.status()).isEqualTo(ExternalTenantCollectionStatus.PAID);
            assertThat(summary.overdueDays()).isNull();
        });
    }

    @Test
    @DisplayName("선택 월 합계는 세입자 원본이 아니라 그 월 청구 정책의 관리비와 납부일로 계산한다")
    void propertySummaryUsesMaintenanceFeeInSelectedMonthTotal() {
        Tenant tenant = TenantFixture.builder()
                .tenantId(10L)
                .userId(1L)
                .propertyId(1L)
                .rentPrice(500_000L)
                .paymentDay(5)
                .startDate(LocalDate.of(2026, 7, 1))
                .build();
        TenantBillingPolicy policy = TenantBillingPolicy.builder()
                .tenantId(10L)
                .effectiveFromMonth(LocalDate.of(2026, 7, 1))
                .rentPrice(500_000L)
                .maintenanceFee(50_000L)
                .paymentDay(25)
                .build();
        givenCollectionData(List.of(tenant), List.of());
        given(tenantBillingPolicyRepository.findAllByTenantIdInAndDeletedAtIsNull(List.of(10L)))
                .willReturn(List.of(policy));

        PropertySummaryResponse response =
                propertySummaryReader(LocalDate.of(2026, 7, 10)).getPropertySummary(1L, 1L, YearMonth.of(2026, 7));

        assertThat(response.totalAmount()).isEqualTo(550_000L);
        assertThat(response.scheduledAmount()).isEqualTo(550_000L);
        assertThat(response.tenants()).singleElement().satisfies(item -> {
            assertThat(item.rentAmount()).isEqualTo(500_000L);
            assertThat(item.maintenanceFee()).isEqualTo(50_000L);
            assertThat(item.totalMonthlyCharge()).isEqualTo(550_000L);
            assertThat(item.paymentDay()).isEqualTo(25);
            assertThat(item.billingTiming()).isEqualTo(ExternalBillingTiming.PREPAID);
        });
    }

    @Test
    @DisplayName("후불 계약의 마지막 달 청구는 종료 후에도 남기고 다음 달 납부일 기준으로 예정·미납·연체를 나눈다")
    void propertySummaryKeepsFinalPostpaidBillingAndClassifiesByNextMonthDueDate() {
        Tenant tenant = TenantFixture.builder()
                .tenantId(10L)
                .userId(1L)
                .propertyId(1L)
                .rentPrice(500_000L)
                .paymentDay(25)
                .billingTiming(BillingTiming.POSTPAID)
                .startDate(LocalDate.of(2026, 7, 1))
                .endDate(LocalDate.of(2026, 7, 31))
                .build();
        givenCollectionData(List.of(tenant), List.of());

        PropertySummaryResponse onDueDate =
                propertySummaryReader(LocalDate.of(2026, 8, 25)).getPropertySummary(1L, 1L, YearMonth.of(2026, 7));
        PropertySummaryResponse afterDueDate =
                propertySummaryReader(LocalDate.of(2026, 8, 26)).getPropertySummary(1L, 1L, YearMonth.of(2026, 7));
        PropertySummaryResponse nextMonth =
                propertySummaryReader(LocalDate.of(2026, 9, 1)).getPropertySummary(1L, 1L, YearMonth.of(2026, 7));
        PropertySummaryResponse nextDueDate =
                propertySummaryReader(LocalDate.of(2026, 9, 25)).getPropertySummary(1L, 1L, YearMonth.of(2026, 7));

        assertThat(onDueDate.scheduledAmount()).isEqualTo(500_000L);
        assertThat(onDueDate.tenants()).singleElement().satisfies(item -> {
            assertThat(item.status()).isEqualTo(ExternalTenantCollectionStatus.SCHEDULED);
            assertThat(item.billingTiming()).isEqualTo(ExternalBillingTiming.POSTPAID);
            assertThat(item.paymentDueDate()).isEqualTo(LocalDate.of(2026, 8, 25));
        });
        assertThat(afterDueDate.unpaidAmount()).isEqualTo(500_000L);
        assertThat(afterDueDate.tenants())
                .singleElement()
                .satisfies(item -> assertThat(item.status()).isEqualTo(ExternalTenantCollectionStatus.UNPAID));
        assertThat(nextMonth.unpaidAmount()).isEqualTo(500_000L);
        assertThat(nextMonth.overdueAmount()).isZero();
        assertThat(nextMonth.tenants())
                .singleElement()
                .satisfies(item -> assertThat(item.status()).isEqualTo(ExternalTenantCollectionStatus.UNPAID));
        assertThat(nextDueDate.overdueAmount()).isEqualTo(500_000L);
        assertThat(nextDueDate.tenants())
                .singleElement()
                .satisfies(item -> assertThat(item.status()).isEqualTo(ExternalTenantCollectionStatus.OVERDUE));
    }

    @ParameterizedTest
    @CsvSource({"2026-03, 10100000", "2026-04, 100000", "2027-02, 100000", "2027-03, 100000", "2028-02, 100000"})
    @DisplayName("일시납 요약은 시작월에 총액을 더하고 13개월차를 포함한 나머지 달은 관리비만 청구한다")
    void oneTimeSummaryReturnsTheContractRentOnlyInTheFirstMonth(String month, long expectedCharge) {
        YearMonth billingMonth = YearMonth.parse(month);
        givenCollectionData(List.of(yearlyTenant(LocalDate.of(2028, 3, 19), 100_000L)), List.of());

        PropertySummaryResponse response =
                propertySummaryReader(LocalDate.of(2026, 3, 1)).getPropertySummary(1L, 1L, billingMonth);

        assertThat(response.totalAmount()).isEqualTo(expectedCharge);
        assertThat(response.scheduledAmount()).isEqualTo(expectedCharge);
        assertThat(response.tenants()).singleElement().satisfies(item -> {
            assertThat(item.rentBillingCycle())
                    .isEqualTo(com.landy.usecases.rental.tenant.application.type.ExternalBillingCycle.ONE_TIME);
            assertThat(item.rentAmount()).isEqualTo(10_000_000L);
            assertThat(item.maintenanceFee()).isEqualTo(100_000L);
            assertThat(item.totalMonthlyCharge()).isEqualTo(expectedCharge);
            assertThat(item.status()).isEqualTo(ExternalTenantCollectionStatus.SCHEDULED);
        });
        verify(paymentRepository)
                .findAllByUserIdAndTenantIdInAndBillingMonthBetweenAndDeletedAtIsNull(
                        1L, List.of(10L), LocalDate.of(2026, 3, 1), billingMonth.atDay(1));
    }

    @Test
    @DisplayName("관리비 없는 연세 계약은 연세가 없는 달에 청구액 없이 납부 완료로 본다")
    void allInclusiveYearlySummaryHasNoChargeInMonthWithoutAnnualRent() {
        YearMonth billingMonth = YearMonth.of(2026, 4);
        givenCollectionData(List.of(yearlyTenant(LocalDate.of(2027, 3, 19), 0L)), List.of());

        PropertySummaryResponse response =
                propertySummaryReader(LocalDate.of(2026, 3, 1)).getPropertySummary(1L, 1L, billingMonth);

        assertThat(response.totalAmount()).isZero();
        assertThat(response.tenants()).singleElement().satisfies(item -> {
            assertThat(item.rentAmount()).isEqualTo(10_000_000L);
            assertThat(item.maintenanceFee()).isZero();
            assertThat(item.totalMonthlyCharge()).isZero();
            assertThat(item.status()).isEqualTo(ExternalTenantCollectionStatus.PAID);
        });
    }

    @Test
    @DisplayName("1년 연세 계약은 납부일이 계약 종료일보다 앞서도 13번째 달 관리비를 더하지 않는다")
    void oneYearSummaryDoesNotAddThirteenthMaintenanceChargeEvenWhenPaymentDayIsBeforeContractEnd() {
        YearMonth billingMonth = YearMonth.of(2027, 3);
        givenCollectionData(List.of(yearlyTenant(LocalDate.of(2027, 3, 19), 100_000L)), List.of());

        PropertySummaryResponse response =
                propertySummaryReader(LocalDate.of(2026, 3, 1)).getPropertySummary(1L, 1L, billingMonth);

        assertThat(response.totalAmount()).isZero();
        assertThat(response.tenants()).singleElement().satisfies(item -> {
            assertThat(item.totalMonthlyCharge()).isZero();
            assertThat(item.status()).isEqualTo(ExternalTenantCollectionStatus.PAID);
        });
    }

    @Test
    @DisplayName("종료된 연세 계약은 선택 월 청구 없이 이월 연체만 따로 집계한다")
    void endedYearlyContractKeepsCarriedOverdueSeparateFromSelectedMonthCharge() {
        YearMonth billingMonth = YearMonth.of(2027, 4);
        givenCollectionData(List.of(yearlyTenant(LocalDate.of(2027, 3, 19), 100_000L)), List.of());

        PropertySummaryResponse response =
                propertySummaryReader(LocalDate.of(2027, 4, 1)).getPropertySummary(1L, 1L, billingMonth);

        assertThat(response.totalAmount()).isEqualTo(11_200_000L);
        assertThat(response.overdueAmount()).isEqualTo(11_200_000L);
        assertThat(response.tenants()).singleElement().satisfies(item -> {
            assertThat(item.totalMonthlyCharge()).isZero();
            assertThat(item.overdueAmount()).isEqualTo(11_200_000L);
            assertThat(item.status()).isEqualTo(ExternalTenantCollectionStatus.OVERDUE);
        });
    }

    @Test
    @DisplayName("활성 임차인이 없으면 납부 조회 없이 모든 금액을 0으로 반환한다")
    void emptyPropertyReturnsZeroSummaryWithoutPaymentQuery() {
        givenAccessibleProperty(1L);
        given(tenantRepository.findAllByUserIdAndPropertyIdAndDeletedAtIsNullOrderByCreatedAtDesc(1L, 1L))
                .willReturn(List.of());

        PropertySummaryResponse response =
                propertySummaryReader(LocalDate.of(2026, 7, 10)).getPropertySummary(1L, 1L, YearMonth.of(2026, 7));

        assertThat(response.depositTotalAmount()).isZero();
        assertThat(response.totalAmount()).isZero();
        assertThat(response.paidAmount()).isZero();
        assertThat(response.unpaidAmount()).isZero();
        assertThat(response.scheduledAmount()).isZero();
        assertThat(response.overdueAmount()).isZero();
        assertThat(response.tenants()).isEmpty();
        verifyNoInteractions(paymentRepository);
    }

    @Test
    @DisplayName("존재하지 않는 건물의 수납 통계 조회는 PROPERTY_NOT_FOUND를 던진다")
    void missingPropertyThrowsNotFound() {
        given(propertyRepository.findByPropertyIdAndDeletedAtIsNull(1L)).willReturn(Optional.empty());

        assertThatThrownBy(() -> propertySummaryReader(LocalDate.of(2026, 7, 10))
                        .getPropertySummary(1L, 1L, YearMonth.of(2026, 7)))
                .isInstanceOf(BusinessException.class)
                .extracting("errorCode")
                .isEqualTo(ErrorCode.PROPERTY_NOT_FOUND);
    }

    @Test
    @DisplayName("타인 소유 건물의 수납 통계 조회는 PROPERTY_FORBIDDEN을 던진다")
    void otherUsersPropertyThrowsForbidden() {
        givenAccessibleProperty(999L);

        assertThatThrownBy(() -> propertySummaryReader(LocalDate.of(2026, 7, 10))
                        .getPropertySummary(1L, 1L, YearMonth.of(2026, 7)))
                .isInstanceOf(BusinessException.class)
                .extracting("errorCode")
                .isEqualTo(ErrorCode.PROPERTY_FORBIDDEN);
    }

    private PropertySummaryReader propertySummaryReader(LocalDate today) {
        Clock clock = Clock.fixed(today.atTime(LocalTime.NOON).atZone(SEOUL).toInstant(), SEOUL);
        return new PropertySummaryReader(
                propertyRepository,
                tenantRepository,
                new TenantBillingDataLoader(tenantBillingPolicyRepository, paymentRepository),
                new PropertySummaryCalculator(new OldestOutstandingBillingCalculator(
                        new DefaultPaymentRuleEngine(new PaymentAllocationPolicy()))),
                roomNameResolver,
                clock);
    }

    private void givenCollectionData(List<Tenant> tenants, List<Payment> payments) {
        givenAccessibleProperty(1L);
        given(tenantRepository.findAllByUserIdAndPropertyIdAndDeletedAtIsNullOrderByCreatedAtDesc(1L, 1L))
                .willReturn(tenants);
        given(tenantBillingPolicyRepository.findAllByTenantIdInAndDeletedAtIsNull(
                        tenants.stream().map(Tenant::getTenantId).toList()))
                .willReturn(tenants.stream()
                        .map(tenant -> billingPolicy(tenant, YearMonth.from(tenant.getStartDate())))
                        .toList());
        given(paymentRepository.findAllByUserIdAndTenantIdInAndBillingMonthBetweenAndDeletedAtIsNull(
                        eq(1L), anyList(), any(LocalDate.class), any(LocalDate.class)))
                .willReturn(payments);
    }

    private void givenAccessibleProperty(Long ownerId) {
        Property property =
                PropertyFixture.builder().propertyId(1L).userId(ownerId).build();
        given(propertyRepository.findByPropertyIdAndDeletedAtIsNull(1L)).willReturn(Optional.of(property));
    }

    private Tenant tenant(
            Long tenantId,
            Long rentPrice,
            Long depositAmount,
            Integer paymentDay,
            LocalDate startDate,
            LocalDate endDate) {
        return TenantFixture.builder()
                .tenantId(tenantId)
                .userId(1L)
                .propertyId(1L)
                .rentPrice(rentPrice)
                .depositAmount(depositAmount)
                .paymentDay(paymentDay)
                .startDate(startDate)
                .endDate(endDate)
                .build();
    }

    private Tenant yearlyTenant(LocalDate endDate, long maintenanceFee) {
        return TenantFixture.builder()
                .tenantId(10L)
                .userId(1L)
                .propertyId(1L)
                .rentPrice(10_000_000L)
                .maintenanceFee(maintenanceFee)
                .paymentDay(5)
                .rentBillingCycle(BillingCycle.ONE_TIME)
                .startDate(LocalDate.of(2026, 3, 20))
                .endDate(endDate != null ? endDate : LocalDate.of(2027, 3, 19))
                .build();
    }

    private Payment payment(Long paymentId, Long tenantId, String billingMonth, String paidAt, Long amount) {
        return PaymentFixture.builder()
                .paymentId(paymentId)
                .userId(1L)
                .tenantId(tenantId)
                .billingMonth(YearMonth.parse(billingMonth).atDay(1))
                .paidAt(LocalDate.parse(paidAt))
                .amount(amount)
                .build();
    }

    private TenantBillingPolicy billingPolicy(Tenant tenant, YearMonth effectiveFromMonth) {
        return billingPolicy(tenant, effectiveFromMonth, tenant.getPaymentDay());
    }

    private TenantBillingPolicy billingPolicy(Tenant tenant, YearMonth effectiveFromMonth, Integer paymentDay) {
        return TenantBillingPolicy.builder()
                .tenantId(tenant.getTenantId())
                .effectiveFromMonth(effectiveFromMonth.atDay(1))
                .rentPrice(tenant.getRentPrice())
                .maintenanceFee(tenant.getMaintenanceFee())
                .paymentDay(paymentDay)
                .billingTiming(tenant.getBillingTiming())
                .rentBillingCycle(tenant.getRentBillingCycle())
                .build();
    }

    private void assertInvariant(PropertySummaryResponse response) {
        assertThat(response.totalAmount())
                .isEqualTo(response.paidAmount()
                        + response.unpaidAmount()
                        + response.scheduledAmount()
                        + response.overdueAmount());
    }
}
