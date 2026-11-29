package com.landy.core.rental.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.YearMonth;
import java.time.ZoneId;
import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

import com.landy.core.fixture.PaymentFixture;
import com.landy.core.fixture.PropertyFixture;
import com.landy.core.fixture.RoomFixture;
import com.landy.core.fixture.TenantFixture;
import com.landy.core.rental.implementation.RentalCalendarReader;
import com.landy.core.rental.payment.domain.entity.Payment;
import com.landy.core.rental.payment.infra.persistence.PaymentRepository;
import com.landy.core.rental.property.infra.persistence.PropertyRepository;
import com.landy.core.rental.room.implementation.RoomNameResolver;
import com.landy.core.rental.room.infra.persistence.RoomRepository;
import com.landy.core.rental.tenant.domain.entity.Tenant;
import com.landy.core.rental.tenant.domain.entity.TenantBillingPolicy;
import com.landy.core.rental.tenant.domain.type.BillingCycle;
import com.landy.core.rental.tenant.domain.type.BillingTiming;
import com.landy.core.rental.tenant.domain.type.ContractType;
import com.landy.core.rental.tenant.implementation.TenantBillingDataLoader;
import com.landy.core.rental.tenant.infra.persistence.TenantBillingPolicyRepository;
import com.landy.core.rental.tenant.infra.persistence.TenantRepository;
import com.landy.usecases.global.exception.BusinessException;
import com.landy.usecases.global.exception.ErrorCode;
import com.landy.usecases.rental.application.dto.RentalCalendarResponse;
import com.landy.usecases.rental.application.dto.RentalCalendarResponse.Event;
import com.landy.usecases.rental.application.type.RentalCalendarEventType;
import com.landy.usecases.rental.tenant.application.type.ExternalTenantCollectionStatus;

@ExtendWith(MockitoExtension.class)
class RentalCalendarReaderTest {

    @Mock
    private TenantRepository tenantRepository;

    @Mock
    private TenantBillingPolicyRepository policyRepository;

    @Mock
    private PaymentRepository paymentRepository;

    @Mock
    private PropertyRepository propertyRepository;

    @Mock
    private RoomRepository roomRepository;

    @Test
    void placesFinalPostpaidBillingInActualDueMonth() {
        Tenant tenant = TenantFixture.builder()
                .tenantId(10L)
                .startDate(LocalDate.of(2026, 9, 1))
                .endDate(LocalDate.of(2026, 9, 30))
                .billingTiming(BillingTiming.POSTPAID)
                .build();
        givenSources(List.of(tenant), List.of(), List.of());
        Event payment = reader("2026-10-27")
                .getCalendar(1L, YearMonth.of(2026, 10), null)
                .items()
                .getFirst();
        assertThat(payment.eventDate()).isEqualTo(LocalDate.of(2026, 10, 5));
        assertThat(payment.billingMonth()).isEqualTo(YearMonth.of(2026, 9));
        assertThat(payment.eventType()).isEqualTo(RentalCalendarEventType.PAYMENT_DUE);
        assertThat(reader("2026-10-27")
                        .getCalendar(1L, YearMonth.of(2026, 9), null)
                        .items())
                .extracting(Event::eventType)
                .containsExactly(RentalCalendarEventType.CONTRACT_END);
    }

    @Test
    void keepsPaidInstallmentIndependentOfOlderArrears() {
        Tenant tenant = TenantFixture.builder().tenantId(10L).build();
        Payment payment = PaymentFixture.builder()
                .tenantId(10L)
                .billingMonth(LocalDate.of(2026, 10, 1))
                .paidAt(LocalDate.of(2026, 10, 10))
                .amount(600000L)
                .build();
        givenSources(List.of(tenant), List.of(), List.of(payment));
        Event event = reader("2026-10-27")
                .getCalendar(1L, YearMonth.of(2026, 10), null)
                .items()
                .getFirst();
        assertThat(event.billing().status()).isEqualTo(ExternalTenantCollectionStatus.PAID);
        assertThat(event.billing().paidAmount()).isEqualTo(500000L);
        assertThat(event.billing().remainingAmount()).isZero();
    }

    @Test
    void keepsContractEndWithoutBillablePayment() {
        Tenant tenant = TenantFixture.builder()
                .tenantId(10L)
                .rentBillingCycle(BillingCycle.ONE_TIME)
                .maintenanceFee(0L)
                .endDate(LocalDate.of(2026, 10, 31))
                .build();
        givenSources(List.of(tenant), List.of(), List.of());
        assertThat(reader("2026-10-27")
                        .getCalendar(1L, YearMonth.of(2026, 10), null)
                        .items())
                .singleElement()
                .satisfies(event -> {
                    assertThat(event.eventType()).isEqualTo(RentalCalendarEventType.CONTRACT_END);
                    assertThat(event.eventDate()).isEqualTo(LocalDate.of(2026, 10, 31));
                    assertThat(event.billing()).isNull();
                    assertThat(event.billingMonth()).isNull();
                });
    }

    @Test
    void usesEffectiveTermsAndClampsMonthEnd() {
        Tenant tenant = TenantFixture.builder()
                .tenantId(10L)
                .startDate(LocalDate.of(2026, 1, 1))
                .paymentDay(31)
                .build();
        TenantBillingPolicy february = policy("2026-02", 600000L, 31, BillingTiming.PREPAID);
        TenantBillingPolicy march = policy("2026-03", 700000L, 1, BillingTiming.PREPAID);
        givenSources(List.of(tenant), List.of(february, march), List.of());
        Event event = reader("2026-03-05")
                .getCalendar(1L, YearMonth.of(2026, 2), null)
                .items()
                .getFirst();
        assertThat(event.eventDate()).isEqualTo(LocalDate.of(2026, 2, 28));
        assertThat(event.billing().rentAmount()).isEqualTo(600000L);
        assertThat(event.billing().status()).isEqualTo(ExternalTenantCollectionStatus.OVERDUE);
    }

    @Test
    void allowsFutureMonthAndKeepsBothEvents() {
        Tenant later = TenantFixture.builder()
                .tenantId(10L)
                .startDate(LocalDate.of(2026, 12, 1))
                .endDate(LocalDate.of(2027, 1, 5))
                .billingTiming(BillingTiming.POSTPAID)
                .build();
        Tenant earlier = TenantFixture.builder()
                .tenantId(9L)
                .contractType(ContractType.PARKING)
                .build();
        givenSources(List.of(later, earlier), List.of(policy("2027-01", 500000L, 5, BillingTiming.PREPAID)), List.of());
        when(roomRepository.findAllByRoomIdInAndDeletedAtIsNull(any()))
                .thenReturn(List.of(RoomFixture.builder().roomId(1L).name(null).build()));
        RentalCalendarResponse response = reader("2026-10-27").getCalendar(1L, YearMonth.of(2027, 1), null);
        assertThat(response.calculatedAt()).isEqualTo(LocalDateTime.of(2026, 10, 27, 12, 0));
        assertThat(response.items()).extracting(Event::tenantId).containsExactly(9L, 10L, 10L, 10L);
        assertThat(response.items())
                .extracting(Event::eventType)
                .containsExactly(
                        RentalCalendarEventType.PAYMENT_DUE, RentalCalendarEventType.PAYMENT_DUE,
                        RentalCalendarEventType.PAYMENT_DUE, RentalCalendarEventType.CONTRACT_END);
        assertThat(response.items())
                .extracting(Event::billingMonth)
                .containsExactly(YearMonth.of(2027, 1), YearMonth.of(2026, 12), YearMonth.of(2027, 1), null);
        assertThat(response.items()).extracting(Event::eventDate).containsOnly(LocalDate.of(2027, 1, 5));
        assertThat(response.items().getFirst().roomNumber()).isEqualTo("주차");
    }

    @Test
    void readsCurrentPaymentStateForPastSchedule() {
        Tenant tenant = TenantFixture.builder().tenantId(10L).build();
        Payment payment = PaymentFixture.builder()
                .tenantId(10L)
                .billingMonth(LocalDate.of(2026, 8, 1))
                .paidAt(LocalDate.of(2026, 10, 20))
                .amount(500000L)
                .build();
        givenSources(List.of(tenant), List.of(), List.of(payment));
        Event event = reader("2026-10-27")
                .getCalendar(1L, YearMonth.of(2026, 8), null)
                .items()
                .getFirst();
        assertThat(event.billing().paidAmount()).isEqualTo(500000L);
        assertThat(event.billing().status()).isEqualTo(ExternalTenantCollectionStatus.PAID);
    }

    @Test
    void validatesActivePropertyBeforeLoadingSources() {
        when(propertyRepository.findByPropertyIdAndDeletedAtIsNull(11L)).thenReturn(Optional.empty());
        assertError(
                () -> reader("2026-10-27").getCalendar(1L, YearMonth.of(2026, 10), 11L), ErrorCode.PROPERTY_NOT_FOUND);
        when(propertyRepository.findByPropertyIdAndDeletedAtIsNull(12L))
                .thenReturn(Optional.of(
                        PropertyFixture.builder().propertyId(12L).userId(2L).build()));
        assertError(
                () -> reader("2026-10-27").getCalendar(1L, YearMonth.of(2026, 10), 12L), ErrorCode.PROPERTY_FORBIDDEN);
        verifyNoInteractions(tenantRepository, policyRepository, paymentRepository, roomRepository);
    }

    @ParameterizedTest
    @ValueSource(longs = {0, -1})
    void rejectsNonpositivePropertyBeforeLookup(long propertyId) {
        assertError(
                () -> reader("2026-10-27").getCalendar(1L, YearMonth.of(2026, 10), propertyId),
                ErrorCode.QUERY_PARAM_INVALID);
        verifyNoInteractions(propertyRepository, tenantRepository, policyRepository, paymentRepository, roomRepository);
    }

    @Test
    void loadsSourcesInBulkAndFiltersCandidateDates() {
        Tenant first = TenantFixture.builder().tenantId(10L).build();
        Tenant second = TenantFixture.builder().tenantId(11L).roomId(2L).build();
        Tenant ended = TenantFixture.builder()
                .tenantId(12L)
                .endDate(LocalDate.of(2026, 8, 31))
                .build();
        Tenant later = TenantFixture.builder()
                .tenantId(13L)
                .startDate(LocalDate.of(2026, 11, 1))
                .build();
        givenSources(List.of(first, second, ended, later), List.of(), List.of());
        RentalCalendarResponse response = reader("2026-10-27").getCalendar(1L, YearMonth.of(2026, 10), null);
        assertThat(response.items()).extracting(Event::tenantId).containsExactly(10L, 11L);
        verify(policyRepository).findAllByTenantIdInAndDeletedAtIsNull(List.of(10L, 11L));
        verify(paymentRepository)
                .findAllByUserIdAndTenantIdInAndBillingMonthBetweenAndDeletedAtIsNull(
                        1L, List.of(10L, 11L), LocalDate.of(2026, 9, 1), LocalDate.of(2026, 10, 31));
        verify(roomRepository).findAllByRoomIdInAndDeletedAtIsNull(List.of(1L, 2L));
    }

    @Test
    void usesOwnerAndPropertyScopedActiveContracts() {
        when(propertyRepository.findByPropertyIdAndDeletedAtIsNull(1L))
                .thenReturn(Optional.of(PropertyFixture.builder().propertyId(1L).build()));
        when(tenantRepository.findAllByUserIdAndPropertyIdAndDeletedAtIsNullOrderByCreatedAtDesc(1L, 1L))
                .thenReturn(List.of());
        RentalCalendarResponse response = reader("2026-10-27").getCalendar(1L, YearMonth.of(2026, 10), 1L);
        assertThat(response.propertyId()).isEqualTo(1L);
        assertThat(response.items()).isEmpty();
        verifyNoInteractions(policyRepository, paymentRepository, roomRepository);
    }

    @Test
    void returnsEmptyMonthWithoutLoadingSources() {
        when(tenantRepository.findAllByUserIdAndDeletedAtIsNullOrderByCreatedAtDesc(1L))
                .thenReturn(List.of());
        RentalCalendarResponse response = reader("2026-10-27").getCalendar(1L, YearMonth.of(2026, 10), null);
        assertThat(response.items()).isEmpty();
        assertThat(response.propertyId()).isNull();
        verifyNoInteractions(policyRepository, paymentRepository, roomRepository);
    }

    @Test
    void doesNotHideMissingRoomsOrSourceFailure() {
        givenSources(List.of(TenantFixture.builder().tenantId(10L).build()), List.of(), List.of());
        when(roomRepository.findAllByRoomIdInAndDeletedAtIsNull(any())).thenReturn(List.of());
        assertError(() -> reader("2026-10-27").getCalendar(1L, YearMonth.of(2026, 10), null), ErrorCode.INTERNAL_ERROR);
        IllegalStateException failure = new IllegalStateException("ledger unavailable");
        when(paymentRepository.findAllByUserIdAndTenantIdInAndBillingMonthBetweenAndDeletedAtIsNull(
                        eq(1L), anyList(), any(), any()))
                .thenThrow(failure);
        assertThatThrownBy(() -> reader("2026-10-27").getCalendar(1L, YearMonth.of(2026, 10), null))
                .isSameAs(failure);
    }

    private RentalCalendarReader reader(String today) {
        Clock clock = Clock.fixed(
                LocalDate.parse(today)
                        .atTime(12, 0)
                        .atZone(ZoneId.of("Asia/Seoul"))
                        .toInstant(),
                ZoneId.of("Asia/Seoul"));
        return new RentalCalendarReader(
                tenantRepository,
                new TenantBillingDataLoader(policyRepository, paymentRepository),
                new RoomNameResolver(roomRepository),
                propertyRepository,
                clock);
    }

    private void givenSources(List<Tenant> tenants, List<TenantBillingPolicy> policies, List<Payment> payments) {
        when(tenantRepository.findAllByUserIdAndDeletedAtIsNullOrderByCreatedAtDesc(1L))
                .thenReturn(tenants);
        when(policyRepository.findAllByTenantIdInAndDeletedAtIsNull(anyList())).thenReturn(policies);
        when(paymentRepository.findAllByUserIdAndTenantIdInAndBillingMonthBetweenAndDeletedAtIsNull(
                        eq(1L), anyList(), any(), any()))
                .thenReturn(payments);
        when(roomRepository.findAllByRoomIdInAndDeletedAtIsNull(any()))
                .thenReturn(List.of(
                        RoomFixture.builder().roomId(1L).build(),
                        RoomFixture.builder().roomId(2L).name("102").build()));
    }

    private TenantBillingPolicy policy(String month, long rent, int day, BillingTiming timing) {
        TenantBillingPolicy policy = TenantBillingPolicy.builder()
                .tenantId(10L)
                .effectiveFromMonth(YearMonth.parse(month).atDay(1))
                .rentPrice(rent)
                .paymentDay(day)
                .billingTiming(timing)
                .build();
        ReflectionTestUtils.setField(policy, "tenantBillingPolicyId", 1L);
        return policy;
    }

    private void assertError(Runnable operation, ErrorCode code) {
        assertThatThrownBy(operation::run)
                .isInstanceOf(BusinessException.class)
                .extracting("errorCode")
                .isEqualTo(code);
    }
}
