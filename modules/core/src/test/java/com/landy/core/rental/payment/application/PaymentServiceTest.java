package com.landy.core.rental.payment.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.groups.Tuple.tuple;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.ZoneId;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Captor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.dao.ConcurrencyFailureException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.SliceImpl;
import org.springframework.data.domain.Sort;
import org.springframework.test.util.ReflectionTestUtils;

import com.landy.core.fixture.PaymentFixture;
import com.landy.core.fixture.TenantFixture;
import com.landy.core.global.infra.persistence.ConstraintViolationClassifier;
import com.landy.core.rental.payment.domain.entity.Payment;
import com.landy.core.rental.payment.domain.event.PaymentRecordedEvent;
import com.landy.core.rental.payment.domain.type.PaymentSource;
import com.landy.core.rental.payment.implementation.PaymentAllocationPolicy;
import com.landy.core.rental.payment.implementation.PaymentManager;
import com.landy.core.rental.payment.implementation.PaymentReader;
import com.landy.core.rental.payment.implementation.PaymentWriter;
import com.landy.core.rental.payment.implementation.calculation.DefaultPaymentRuleEngine;
import com.landy.core.rental.payment.infra.persistence.PaymentRepository;
import com.landy.core.rental.tenant.domain.entity.Tenant;
import com.landy.core.rental.tenant.domain.entity.TenantBillingPolicy;
import com.landy.core.rental.tenant.domain.type.BillingTiming;
import com.landy.core.rental.tenant.implementation.TenantBillingPolicyManager;
import com.landy.core.rental.tenant.infra.persistence.TenantRepository;
import com.landy.usecases.global.application.query.PageQuery;
import com.landy.usecases.global.exception.BusinessException;
import com.landy.usecases.global.exception.ErrorCode;
import com.landy.usecases.rental.payment.application.dto.CreatePaymentCommand;
import com.landy.usecases.rental.payment.application.dto.CreatePaymentsCommand;
import com.landy.usecases.rental.payment.application.dto.CreatePaymentsResponse;
import com.landy.usecases.rental.payment.application.dto.PaymentListResponse;
import com.landy.usecases.rental.payment.application.dto.PaymentResponse;
import com.landy.usecases.rental.payment.application.dto.PaymentSettlementResponse;
import com.landy.usecases.rental.payment.application.dto.SettleOverduePaymentsCommand;
import com.landy.usecases.rental.payment.application.dto.UpdatePaymentCommand;
import com.landy.usecases.rental.payment.application.type.ExternalPaymentSource;

@ExtendWith(MockitoExtension.class)
class PaymentServiceTest {

    private static final Sort PAYMENT_SORT = Sort.by(Sort.Direction.DESC, "billingMonth", "paymentId");
    private static final ZoneId ZONE_ID = ZoneId.of("Asia/Seoul");
    private static final Clock CLOCK =
            Clock.fixed(Instant.parse("2026-05-05T00:00:00Z"), ZONE_ID); // today = 2026-05-05
    private static final Clock INITIAL_PAYMENT_HISTORY_CLOCK =
            Clock.fixed(Instant.parse("2026-07-11T00:00:00Z"), ZONE_ID); // today = 2026-07-11
    private static final Clock PAYMENT_DAY_REGISTRATION_CLOCK =
            Clock.fixed(Instant.parse("2026-07-19T00:00:00Z"), ZONE_ID); // today = 2026-07-19
    private static final String PAYMENT_DEDUP_INDEX_NAME = "ux_payments_tenant_billing_month";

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
    private ArgumentCaptor<List<Payment>> initialPaymentsCaptor;

    @BeforeEach
    void defaultBillingPolicyUsesTheTenantValuesForTheRequestedMonth() {
        org.mockito.Mockito.lenient()
                .when(tenantRepository.findByTenantIdForUpdate(any(Long.class)))
                .thenAnswer(invocation -> {
                    Long tenantId = invocation.getArgument(0);
                    return tenantRepository
                            .findActiveByTenantIdForUpdate(tenantId)
                            .or(() -> Optional.of(
                                    TenantFixture.builder().tenantId(tenantId).build()));
                });
        lenient()
                .when(tenantBillingPolicyManager.getBillingPolicy(any(Long.class), any(YearMonth.class)))
                .thenAnswer(invocation -> {
                    Long tenantId = invocation.getArgument(0);
                    YearMonth billingMonth = invocation.getArgument(1);
                    Tenant tenant = tenantRepository
                            .findActiveByTenantIdForUpdate(tenantId)
                            .or(() -> tenantRepository.findByTenantIdForUpdate(tenantId))
                            .orElseGet(() ->
                                    TenantFixture.builder().tenantId(tenantId).build());
                    return TenantBillingPolicy.builder()
                            .tenantId(tenantId)
                            .effectiveFromMonth(billingMonth.atDay(1))
                            .rentPrice(tenant.getRentPrice())
                            .maintenanceFee(tenant.getMaintenanceFee())
                            .paymentDay(tenant.getPaymentDay())
                            .billingTiming(tenant.getBillingTiming())
                            .build();
                });
        lenient()
                .when(tenantBillingPolicyManager.getBillingPolicies(any(), any()))
                .thenAnswer(invocation -> {
                    List<Tenant> tenants = invocation.getArgument(0);
                    Map<Long, List<YearMonth>> billingMonthsByTenant = invocation.getArgument(1);
                    Map<Long, Map<YearMonth, TenantBillingPolicy>> result = new LinkedHashMap<>();
                    for (Tenant tenant : tenants) {
                        Map<YearMonth, TenantBillingPolicy> policiesByMonth = new LinkedHashMap<>();
                        for (YearMonth billingMonth : billingMonthsByTenant.get(tenant.getTenantId())) {
                            policiesByMonth.put(
                                    billingMonth,
                                    TenantBillingPolicy.builder()
                                            .tenantId(tenant.getTenantId())
                                            .effectiveFromMonth(billingMonth.atDay(1))
                                            .rentPrice(tenant.getRentPrice())
                                            .maintenanceFee(tenant.getMaintenanceFee())
                                            .paymentDay(tenant.getPaymentDay())
                                            .billingTiming(tenant.getBillingTiming())
                                            .build());
                        }
                        result.put(tenant.getTenantId(), policiesByMonth);
                    }
                    return result;
                });
    }

    @Test
    void getPaymentsReturnsAllCurrentUsersPaymentsWhenTenantIdIsMissing() {
        Payment payment = payment(100L, 10L);
        PageQuery pageable = new PageQuery(0, 20);
        Pageable paymentPageable = sortedPaymentPageable(0, 20);
        given(paymentRepository.findSliceByUserId(1L, null, null, paymentPageable))
                .willReturn(new SliceImpl<>(List.of(payment), paymentPageable, false));
        PaymentService paymentService = paymentService();

        PaymentListResponse response = paymentService.getPayments(1L, null, null, null, pageable);

        assertThat(response.items()).hasSize(1);
        assertThat(response.items().getFirst().paymentId()).isEqualTo(100L);
        assertThat(response.items().getFirst().tenantId()).isEqualTo(10L);
        assertThat(response.page()).isEqualTo(1);
        assertThat(response.size()).isEqualTo(20);
        assertThat(response.hasNext()).isFalse();
    }

    @Test
    void getPaymentsKeepsPageIndexAndSortWhenCappingSize() {
        Pageable expected = sortedPaymentPageable(1, 100);
        given(paymentRepository.findSliceByUserId(1L, null, null, expected))
                .willReturn(new SliceImpl<>(List.of(), expected, false));

        PaymentListResponse response = paymentService().getPayments(1L, null, null, null, new PageQuery(1, 500));

        verify(paymentRepository).findSliceByUserId(1L, null, null, expected);
        assertThat(response.page()).isEqualTo(2);
        assertThat(response.size()).isEqualTo(100);
        assertThat(response.hasNext()).isFalse();
    }

    @Test
    void getPaymentsReturnsCurrentUsersTenantPaymentsWithBillingMonthRange() {
        given(tenantRepository.findByTenantIdAndDeletedAtIsNull(10L)).willReturn(Optional.of(tenant(10L, 1L)));
        Payment payment = payment(100L, 10L);
        PageQuery pageable = new PageQuery(0, 20);
        Pageable paymentPageable = sortedPaymentPageable(0, 20);
        YearMonth from = YearMonth.of(2026, 5);
        YearMonth to = YearMonth.of(2026, 6);
        given(paymentRepository.findSliceByUserIdAndTenantId(
                        1L, 10L, LocalDate.of(2026, 5, 1), LocalDate.of(2026, 6, 1), paymentPageable))
                .willReturn(new SliceImpl<>(List.of(payment), paymentPageable, true));
        PaymentService paymentService = paymentService();

        PaymentListResponse response = paymentService.getPayments(1L, 10L, from, to, pageable);

        assertThat(response.items()).extracting(PaymentResponse::paymentId).containsExactly(100L);
        assertThat(response.hasNext()).isTrue();
    }

    @Test
    void getPaymentsRejectsInvalidBillingMonthRange() {
        PaymentService paymentService = paymentService();

        assertThatThrownBy(() -> paymentService.getPayments(
                        1L, null, YearMonth.of(2026, 6), YearMonth.of(2026, 5), new PageQuery(0, 20)))
                .isInstanceOf(BusinessException.class)
                .extracting("errorCode")
                .isEqualTo(ErrorCode.PAYMENT_DATE_RANGE_INVALID);
    }

    @Test
    void createPaymentSavesPaymentAndPublishesRecordedEventWithRequestedSource() {
        givenAccessibleTenant();
        given(paymentRepository.saveAndFlush(any(Payment.class))).willAnswer(invocation -> {
            Payment payment = invocation.getArgument(0);
            ReflectionTestUtils.setField(payment, "paymentId", 100L);
            return payment;
        });
        PaymentService paymentService = paymentService();
        CreatePaymentCommand request = new CreatePaymentCommand(
                10L,
                YearMonth.of(2026, 5),
                LocalDate.of(2026, 5, 5),
                500000L,
                null,
                null,
                ExternalPaymentSource.BANK_AUTO);

        PaymentResponse response = paymentService.createPayment(1L, request);

        assertThat(response.paymentId()).isEqualTo(100L);
        verify(paymentRepository).saveAndFlush(paymentCaptor.capture());
        Payment saved = paymentCaptor.getValue();
        assertThat(saved.getUserId()).isEqualTo(1L);
        assertThat(saved.getTenantId()).isEqualTo(10L);
        assertThat(saved.getBillingMonth()).isEqualTo(LocalDate.of(2026, 5, 1));
        assertThat(saved.getPaidAt()).isEqualTo(LocalDate.of(2026, 5, 5));
        assertThat(saved.getAmount()).isEqualTo(500000L);
        assertThat(saved.getRentAmount()).isEqualTo(500000L);
        assertThat(saved.getMaintenanceAmount()).isZero();
        assertThat(response.rentAmount()).isEqualTo(500000L);
        assertThat(response.maintenanceAmount()).isZero();
        assertThat(saved.getPaymentSource()).isEqualTo(PaymentSource.BANK_AUTO);
        ArgumentCaptor<PaymentRecordedEvent> eventCaptor = ArgumentCaptor.forClass(PaymentRecordedEvent.class);
        verify(eventPublisher).publishEvent(eventCaptor.capture());
        PaymentRecordedEvent event = eventCaptor.getValue();
        assertThat(event.paymentId()).isEqualTo(100L);
        assertThat(event.userId()).isEqualTo(1L);
        assertThat(event.tenantId()).isEqualTo(10L);
        assertThat(event.source()).isEqualTo(PaymentSource.BANK_AUTO);
    }

    @Test
    void createPaymentRejectsDuplicateBillingMonth() {
        givenAccessibleTenant();
        given(paymentRepository.existsByTenantIdAndBillingMonthAndDeletedAtIsNull(10L, LocalDate.of(2026, 5, 1)))
                .willReturn(true);
        PaymentService paymentService = paymentService();
        CreatePaymentCommand request = createPaymentRequest(10L, YearMonth.of(2026, 5), LocalDate.of(2026, 5, 5));

        assertThatThrownBy(() -> paymentService.createPayment(1L, request))
                .isInstanceOf(BusinessException.class)
                .extracting("errorCode")
                .isEqualTo(ErrorCode.PAYMENT_DUPLICATED);
    }

    @Test
    void createPaymentConvertsUniqueIndexRaceToDuplicateError() {
        givenAccessibleTenant();
        given(paymentRepository.existsByTenantIdAndBillingMonthAndDeletedAtIsNull(10L, LocalDate.of(2026, 5, 1)))
                .willReturn(false);
        given(paymentRepository.saveAndFlush(any(Payment.class)))
                .willThrow(new DataIntegrityViolationException(PAYMENT_DEDUP_INDEX_NAME));
        PaymentService paymentService = paymentService();
        CreatePaymentCommand request = createPaymentRequest(10L, YearMonth.of(2026, 5), LocalDate.of(2026, 5, 5));

        assertThatThrownBy(() -> paymentService.createPayment(1L, request))
                .isInstanceOf(BusinessException.class)
                .extracting("errorCode")
                .isEqualTo(ErrorCode.PAYMENT_DUPLICATED);
    }

    @Test
    void createPaymentPropagatesUnrelatedDataIntegrityViolation() {
        givenAccessibleTenant();
        given(paymentRepository.existsByTenantIdAndBillingMonthAndDeletedAtIsNull(10L, LocalDate.of(2026, 5, 1)))
                .willReturn(false);
        DataIntegrityViolationException exception = new DataIntegrityViolationException("payments_not_null");
        given(paymentRepository.saveAndFlush(any(Payment.class))).willThrow(exception);
        PaymentService paymentService = paymentService();
        CreatePaymentCommand request = createPaymentRequest(10L, YearMonth.of(2026, 5), LocalDate.of(2026, 5, 5));

        assertThatThrownBy(() -> paymentService.createPayment(1L, request)).isSameAs(exception);
    }

    @Test
    void createPaymentsSavesValidatedPaymentsAtOnceAndKeepsRequestOrder() {
        Tenant tenant = tenant(10L, 1L);
        given(tenantRepository.findAllActiveByTenantIdInForUpdate(List.of(10L))).willReturn(List.of(tenant));
        given(paymentRepository.findAllByTenantIdInAndBillingMonthInAndDeletedAtIsNull(
                        List.of(10L), List.of(LocalDate.of(2026, 5, 1), LocalDate.of(2026, 4, 1))))
                .willReturn(List.of());
        given(paymentRepository.saveAllAndFlush(any())).willAnswer(invocation -> {
            List<Payment> payments = invocation.getArgument(0);
            ReflectionTestUtils.setField(payments.get(0), "paymentId", 100L); // 4월
            ReflectionTestUtils.setField(payments.get(1), "paymentId", 101L); // 5월
            return payments;
        });
        PaymentService paymentService = paymentService();
        CreatePaymentsCommand request = new CreatePaymentsCommand(List.of(
                createPaymentRequest(10L, YearMonth.of(2026, 5), LocalDate.of(2026, 5, 5)),
                createPaymentRequest(10L, YearMonth.of(2026, 4), LocalDate.of(2026, 4, 5))));

        CreatePaymentsResponse response = paymentService.createPayments(1L, request);

        assertThat(response.items())
                .extracting(PaymentResponse::paymentId, PaymentResponse::billingMonth)
                .containsExactly(tuple(101L, YearMonth.of(2026, 5)), tuple(100L, YearMonth.of(2026, 4)));
        verify(paymentRepository).saveAllAndFlush(initialPaymentsCaptor.capture());
        assertThat(initialPaymentsCaptor.getValue())
                .extracting(Payment::getBillingMonth)
                .containsExactly(LocalDate.of(2026, 4, 1), LocalDate.of(2026, 5, 1));
        verify(paymentRepository, never()).saveAndFlush(any(Payment.class));
        ArgumentCaptor<PaymentRecordedEvent> eventCaptor = ArgumentCaptor.forClass(PaymentRecordedEvent.class);
        verify(eventPublisher, times(2)).publishEvent(eventCaptor.capture());
        assertThat(eventCaptor.getAllValues())
                .extracting(PaymentRecordedEvent::paymentId, PaymentRecordedEvent::tenantId)
                .containsExactly(tuple(101L, 10L), tuple(100L, 10L));
        verify(tenantBillingPolicyManager).getBillingPolicies(any(), any());
        verify(tenantBillingPolicyManager, never()).getBillingPolicy(any(), any());
    }

    @Test
    void createPaymentsKeepsExplicitRentAndMaintenanceAllocation() {
        Tenant tenant = TenantFixture.builder()
                .tenantId(10L)
                .userId(1L)
                .rentPrice(500_000L)
                .maintenanceFee(50_000L)
                .paymentDay(5)
                .startDate(LocalDate.of(2026, 4, 1))
                .build();
        given(tenantRepository.findAllActiveByTenantIdInForUpdate(List.of(10L))).willReturn(List.of(tenant));
        given(paymentRepository.findAllByTenantIdInAndBillingMonthInAndDeletedAtIsNull(
                        List.of(10L), List.of(LocalDate.of(2026, 5, 1))))
                .willReturn(List.of());
        given(paymentRepository.saveAllAndFlush(any())).willAnswer(invocation -> {
            List<Payment> payments = invocation.getArgument(0);
            ReflectionTestUtils.setField(payments.getFirst(), "paymentId", 100L);
            return payments;
        });
        PaymentService paymentService = paymentService();
        CreatePaymentsCommand request = new CreatePaymentsCommand(List.of(new CreatePaymentCommand(
                10L,
                YearMonth.of(2026, 5),
                LocalDate.of(2026, 5, 5),
                500_000L,
                450_000L,
                50_000L,
                ExternalPaymentSource.MANUAL)));

        CreatePaymentsResponse response = paymentService.createPayments(1L, request);

        verify(paymentRepository).saveAllAndFlush(initialPaymentsCaptor.capture());
        assertThat(initialPaymentsCaptor.getValue().getFirst()).satisfies(payment -> {
            assertThat(payment.getRentAmount()).isEqualTo(450_000L);
            assertThat(payment.getMaintenanceAmount()).isEqualTo(50_000L);
        });
        assertThat(response.items().getFirst()).satisfies(payment -> {
            assertThat(payment.rentAmount()).isEqualTo(450_000L);
            assertThat(payment.maintenanceAmount()).isEqualTo(50_000L);
        });
    }

    @Test
    void createPaymentsSupportsMultipleAccessibleTenantsWithoutCrossTenantConflicts() {
        Tenant tenant10 = tenant(10L, 1L);
        Tenant tenant20 = tenant(20L, 1L);
        given(tenantRepository.findAllActiveByTenantIdInForUpdate(List.of(20L, 10L)))
                .willReturn(List.of(tenant10, tenant20));
        given(paymentRepository.findAllByTenantIdInAndBillingMonthInAndDeletedAtIsNull(
                        List.of(20L, 10L), List.of(LocalDate.of(2026, 5, 1))))
                .willReturn(List.of());
        given(paymentRepository.saveAllAndFlush(any())).willAnswer(invocation -> {
            List<Payment> payments = invocation.getArgument(0);
            ReflectionTestUtils.setField(payments.get(0), "paymentId", 100L);
            ReflectionTestUtils.setField(payments.get(1), "paymentId", 101L);
            return payments;
        });
        PaymentService paymentService = paymentService();
        CreatePaymentsCommand request = new CreatePaymentsCommand(List.of(
                createPaymentRequest(20L, YearMonth.of(2026, 5), LocalDate.of(2026, 5, 5)),
                createPaymentRequest(10L, YearMonth.of(2026, 5), LocalDate.of(2026, 5, 5))));

        CreatePaymentsResponse response = paymentService.createPayments(1L, request);

        assertThat(response.items())
                .extracting(PaymentResponse::tenantId, PaymentResponse::billingMonth)
                .containsExactly(tuple(20L, YearMonth.of(2026, 5)), tuple(10L, YearMonth.of(2026, 5)));
        verify(paymentRepository).saveAllAndFlush(any());
    }

    @Test
    void createPaymentsReportsOnlyTheTenantWhoseExistingPaymentConflicts() {
        Tenant tenant10 = tenant(10L, 1L);
        Tenant tenant20 = tenant(20L, 1L);
        given(tenantRepository.findAllActiveByTenantIdInForUpdate(List.of(20L, 10L)))
                .willReturn(List.of(tenant10, tenant20));
        Payment existingPayment = PaymentFixture.builder()
                .paymentId(90L)
                .userId(1L)
                .tenantId(10L)
                .billingMonth(LocalDate.of(2026, 5, 1))
                .build();
        given(paymentRepository.findAllByTenantIdInAndBillingMonthInAndDeletedAtIsNull(
                        List.of(20L, 10L), List.of(LocalDate.of(2026, 5, 1))))
                .willReturn(List.of(existingPayment));
        PaymentService paymentService = paymentService();
        CreatePaymentsCommand request = new CreatePaymentsCommand(List.of(
                createPaymentRequest(20L, YearMonth.of(2026, 5), LocalDate.of(2026, 5, 5)),
                createPaymentRequest(10L, YearMonth.of(2026, 5), LocalDate.of(2026, 5, 5))));

        assertThatThrownBy(() -> paymentService.createPayments(1L, request))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("payments[1]")
                .extracting("errorCode")
                .isEqualTo(ErrorCode.PAYMENT_DUPLICATED);

        verify(paymentRepository, never()).saveAllAndFlush(any());
    }

    @Test
    void createPaymentsRejectsDuplicateKeysInsideRequestBeforeWriting() {
        given(tenantRepository.findAllActiveByTenantIdInForUpdate(List.of(10L))).willReturn(List.of(tenant(10L, 1L)));
        PaymentService paymentService = paymentService();
        CreatePaymentCommand duplicate = createPaymentRequest(10L, YearMonth.of(2026, 5), LocalDate.of(2026, 5, 5));
        CreatePaymentsCommand request = new CreatePaymentsCommand(List.of(duplicate, duplicate));

        assertThatThrownBy(() -> paymentService.createPayments(1L, request))
                .isInstanceOf(BusinessException.class)
                .extracting("errorCode")
                .isEqualTo(ErrorCode.PAYMENT_DUPLICATED);

        verify(paymentRepository, never()).saveAllAndFlush(any());
        verify(eventPublisher, never()).publishEvent(any(PaymentRecordedEvent.class));
    }

    @Test
    void createPaymentsRejectsExistingPaymentBeforeWritingAnyPayment() {
        given(tenantRepository.findAllActiveByTenantIdInForUpdate(List.of(10L))).willReturn(List.of(tenant(10L, 1L)));
        Payment existingPayment = PaymentFixture.builder()
                .paymentId(90L)
                .userId(1L)
                .tenantId(10L)
                .billingMonth(LocalDate.of(2026, 5, 1))
                .build();
        given(paymentRepository.findAllByTenantIdInAndBillingMonthInAndDeletedAtIsNull(
                        List.of(10L), List.of(LocalDate.of(2026, 4, 1), LocalDate.of(2026, 5, 1))))
                .willReturn(List.of(existingPayment));
        PaymentService paymentService = paymentService();
        CreatePaymentsCommand request = new CreatePaymentsCommand(List.of(
                createPaymentRequest(10L, YearMonth.of(2026, 4), LocalDate.of(2026, 4, 5)),
                createPaymentRequest(10L, YearMonth.of(2026, 5), LocalDate.of(2026, 5, 5))));

        assertThatThrownBy(() -> paymentService.createPayments(1L, request))
                .isInstanceOf(BusinessException.class)
                .extracting("errorCode")
                .isEqualTo(ErrorCode.PAYMENT_DUPLICATED);

        verify(paymentRepository, never()).saveAllAndFlush(any());
        verify(eventPublisher, never()).publishEvent(any(PaymentRecordedEvent.class));
    }

    @Test
    void createPaymentsRejectsInaccessibleTenantBeforeWriting() {
        given(tenantRepository.findAllActiveByTenantIdInForUpdate(List.of(10L, 20L)))
                .willReturn(List.of(tenant(10L, 1L), tenant(20L, 2L)));
        PaymentService paymentService = paymentService();
        CreatePaymentsCommand request = new CreatePaymentsCommand(List.of(
                createPaymentRequest(10L, YearMonth.of(2026, 4), LocalDate.of(2026, 4, 5)),
                createPaymentRequest(20L, YearMonth.of(2026, 5), LocalDate.of(2026, 5, 5))));

        assertThatThrownBy(() -> paymentService.createPayments(1L, request))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("payments[1]")
                .extracting("errorCode")
                .isEqualTo(ErrorCode.TENANT_FORBIDDEN);

        verify(paymentRepository, never()).saveAllAndFlush(any());
        verify(eventPublisher, never()).publishEvent(any(PaymentRecordedEvent.class));
    }

    @Test
    void createPaymentsValidatesEveryRequestBeforeWriting() {
        given(tenantRepository.findAllActiveByTenantIdInForUpdate(List.of(10L))).willReturn(List.of(tenant(10L, 1L)));
        PaymentService paymentService = paymentService();
        CreatePaymentsCommand request = new CreatePaymentsCommand(List.of(
                createPaymentRequest(10L, YearMonth.of(2026, 4), LocalDate.of(2026, 4, 5)),
                createPaymentRequest(10L, YearMonth.of(2026, 5), LocalDate.of(2026, 5, 6))));

        assertThatThrownBy(() -> paymentService.createPayments(1L, request))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("payments[1]")
                .extracting("errorCode")
                .isEqualTo(ErrorCode.PAYMENT_PAID_AT_IN_FUTURE);

        verify(paymentRepository, never()).saveAllAndFlush(any());
        verify(eventPublisher, never()).publishEvent(any(PaymentRecordedEvent.class));
    }

    @Test
    void createPaymentsConvertsUniqueIndexRaceToDuplicateError() {
        given(tenantRepository.findAllActiveByTenantIdInForUpdate(List.of(10L))).willReturn(List.of(tenant(10L, 1L)));
        given(paymentRepository.findAllByTenantIdInAndBillingMonthInAndDeletedAtIsNull(
                        List.of(10L), List.of(LocalDate.of(2026, 5, 1))))
                .willReturn(List.of());
        given(paymentRepository.saveAllAndFlush(any()))
                .willThrow(new DataIntegrityViolationException(PAYMENT_DEDUP_INDEX_NAME));
        PaymentService paymentService = paymentService();
        CreatePaymentsCommand request = new CreatePaymentsCommand(
                List.of(createPaymentRequest(10L, YearMonth.of(2026, 5), LocalDate.of(2026, 5, 5))));

        assertThatThrownBy(() -> paymentService.createPayments(1L, request))
                .isInstanceOf(BusinessException.class)
                .extracting("errorCode")
                .isEqualTo(ErrorCode.PAYMENT_DUPLICATED);

        verify(eventPublisher, never()).publishEvent(any(PaymentRecordedEvent.class));
    }

    @Test
    void createPaymentsPropagatesDeadlockAsRetryableFailureInsteadOfDuplicate() {
        given(tenantRepository.findAllActiveByTenantIdInForUpdate(List.of(10L))).willReturn(List.of(tenant(10L, 1L)));
        given(paymentRepository.findAllByTenantIdInAndBillingMonthInAndDeletedAtIsNull(
                        List.of(10L), List.of(LocalDate.of(2026, 5, 1))))
                .willReturn(List.of());
        given(paymentRepository.saveAllAndFlush(any())).willThrow(new ConcurrencyFailureException("deadlock"));
        PaymentService paymentService = paymentService();
        CreatePaymentsCommand request = new CreatePaymentsCommand(
                List.of(createPaymentRequest(10L, YearMonth.of(2026, 5), LocalDate.of(2026, 5, 5))));

        // 데드락·락 타임아웃은 재시도 가능한 일시 장애다. 중복(PAYMENT_DUPLICATED)으로 변환하지 않고
        // 전파해 전역 핸들러가 503(transient-conflict)으로 응답한다.
        assertThatThrownBy(() -> paymentService.createPayments(1L, request))
                .isInstanceOf(ConcurrencyFailureException.class);

        verify(eventPublisher, never()).publishEvent(any(PaymentRecordedEvent.class));
    }

    @Test
    void createPaymentsDefensivelyRejectsEmptyBatchOutsideMvcValidation() {
        PaymentService paymentService = paymentService();

        assertThatThrownBy(() -> paymentService.createPayments(1L, new CreatePaymentsCommand(List.of())))
                .isInstanceOf(BusinessException.class)
                .extracting("errorCode")
                .isEqualTo(ErrorCode.REQUEST_BODY_INVALID);

        verify(tenantRepository, never()).findAllByTenantIdInAndDeletedAtIsNull(any());
        verify(paymentRepository, never()).saveAllAndFlush(any());
    }

    @Test
    void createPaymentRejectsFuturePaidAt() {
        givenAccessibleTenant();
        PaymentService paymentService = paymentService();
        CreatePaymentCommand request = new CreatePaymentCommand(
                10L,
                YearMonth.now(CLOCK),
                LocalDate.now(CLOCK).plusDays(1),
                500000L,
                null,
                null,
                ExternalPaymentSource.MANUAL);

        assertThatThrownBy(() -> paymentService.createPayment(1L, request))
                .isInstanceOf(BusinessException.class)
                .extracting("errorCode")
                .isEqualTo(ErrorCode.PAYMENT_PAID_AT_IN_FUTURE);
    }

    @Test
    void createPaymentStoresCanonicalServiceMonthForPostpaidPayment() {
        Tenant tenant = postpaidTenant();
        given(tenantRepository.findActiveByTenantIdForUpdate(10L)).willReturn(Optional.of(tenant));
        given(tenantBillingPolicyManager.getBillingPolicy(10L, YearMonth.of(2026, 7)))
                .willReturn(postpaidPolicy(YearMonth.of(2026, 7)));
        given(paymentRepository.saveAndFlush(any(Payment.class))).willAnswer(invocation -> {
            Payment payment = invocation.getArgument(0);
            ReflectionTestUtils.setField(payment, "paymentId", 100L);
            return payment;
        });
        PaymentService paymentService = paymentService(Clock.fixed(Instant.parse("2026-08-10T00:00:00Z"), ZONE_ID));

        PaymentResponse response = paymentService.createPayment(
                1L,
                new CreatePaymentCommand(
                        10L,
                        YearMonth.of(2026, 7),
                        LocalDate.of(2026, 8, 5),
                        500_000L,
                        null,
                        null,
                        ExternalPaymentSource.BANK_AUTO));

        assertThat(response.billingMonth()).isEqualTo(YearMonth.of(2026, 7));
        verify(paymentRepository).saveAndFlush(paymentCaptor.capture());
        assertThat(paymentCaptor.getValue().getBillingMonth()).isEqualTo(LocalDate.of(2026, 7, 1));
    }

    @Test
    void createPaymentRejectsPostpaidPartialTopUpForSameServiceMonth() {
        Tenant tenant = postpaidTenant();
        given(tenantRepository.findActiveByTenantIdForUpdate(10L)).willReturn(Optional.of(tenant));
        given(tenantBillingPolicyManager.getBillingPolicy(10L, YearMonth.of(2026, 7)))
                .willReturn(postpaidPolicy(YearMonth.of(2026, 7)));
        given(paymentRepository.existsByTenantIdAndBillingMonthAndDeletedAtIsNull(10L, LocalDate.of(2026, 7, 1)))
                .willReturn(true);
        PaymentService paymentService = paymentService(Clock.fixed(Instant.parse("2026-08-10T00:00:00Z"), ZONE_ID));

        assertThatThrownBy(() -> paymentService.createPayment(
                        1L,
                        new CreatePaymentCommand(
                                10L,
                                YearMonth.of(2026, 7),
                                LocalDate.of(2026, 8, 7),
                                300_000L,
                                null,
                                null,
                                ExternalPaymentSource.BANK_AUTO)))
                .isInstanceOf(BusinessException.class)
                .extracting("errorCode")
                .isEqualTo(ErrorCode.PAYMENT_DUPLICATED);

        verify(paymentRepository, never()).saveAndFlush(any(Payment.class));
        verify(eventPublisher, never()).publishEvent(any(PaymentRecordedEvent.class));
    }

    @Test
    void settleOverduePaymentsCompletesEachMissingOrPartialBillingMonth() {
        Tenant tenant = TenantFixture.builder()
                .tenantId(10L)
                .userId(1L)
                .rentPrice(500000L)
                .paymentDay(6)
                .startDate(LocalDate.of(2026, 5, 1))
                .endDate(LocalDate.of(2026, 7, 31))
                .build();
        Payment mayPartial = PaymentFixture.builder()
                .paymentId(101L)
                .userId(1L)
                .tenantId(10L)
                .billingMonth(LocalDate.of(2026, 5, 1))
                .paidAt(LocalDate.of(2026, 5, 25))
                .amount(200000L)
                .paymentSource(PaymentSource.BANK_AUTO)
                .build();
        Payment juneOverpaid = PaymentFixture.builder()
                .paymentId(102L)
                .userId(1L)
                .tenantId(10L)
                .billingMonth(LocalDate.of(2026, 6, 1))
                .paidAt(LocalDate.of(2026, 6, 6))
                .amount(700000L)
                .paymentSource(PaymentSource.MANUAL)
                .build();
        given(tenantRepository.findActiveByTenantIdForUpdate(10L)).willReturn(Optional.of(tenant));
        given(paymentRepository.findAllByUserIdAndTenantIdInAndBillingMonthBetweenAndDeletedAtIsNull(
                        1L, List.of(10L), LocalDate.of(2026, 5, 1), LocalDate.of(2026, 7, 1)))
                .willReturn(List.of(mayPartial, juneOverpaid));
        given(paymentRepository.saveAllAndFlush(any())).willAnswer(invocation -> {
            List<Payment> payments = invocation.getArgument(0);
            payments.stream()
                    .filter(payment -> payment.getPaymentId() == null)
                    .forEach(payment -> ReflectionTestUtils.setField(payment, "paymentId", 103L));
            return payments;
        });
        PaymentService paymentService = paymentService(INITIAL_PAYMENT_HISTORY_CLOCK);

        PaymentSettlementResponse response = paymentService.settleOverduePayments(
                1L, new SettleOverduePaymentsCommand(10L, LocalDate.of(2026, 7, 8)));

        verify(paymentRepository).saveAllAndFlush(initialPaymentsCaptor.capture());
        List<Payment> changedPayments = initialPaymentsCaptor.getValue();
        assertThat(changedPayments).hasSize(2);
        assertThat(changedPayments)
                .extracting(Payment::getBillingMonth)
                .containsExactly(LocalDate.of(2026, 5, 1), LocalDate.of(2026, 7, 1));
        assertThat(changedPayments).allSatisfy(payment -> {
            assertThat(payment.getAmount()).isEqualTo(500000L);
            assertThat(payment.getPaidAt()).isEqualTo(LocalDate.of(2026, 7, 8));
            assertThat(payment.getPaymentSource()).isEqualTo(PaymentSource.MANUAL);
        });
        assertThat(juneOverpaid.getAmount()).isEqualTo(700000L);
        assertThat(response.items())
                .extracting(PaymentResponse::billingMonth)
                .containsExactly(YearMonth.of(2026, 7), YearMonth.of(2026, 5));
        assertThat(response.items()).extracting(PaymentResponse::paymentId).containsExactly(103L, 101L);
        ArgumentCaptor<PaymentRecordedEvent> eventCaptor = ArgumentCaptor.forClass(PaymentRecordedEvent.class);
        verify(eventPublisher).publishEvent(eventCaptor.capture());
        assertThat(eventCaptor.getValue().paymentId()).isEqualTo(103L);
    }

    @Test
    void settleOverduePaymentsIncludesBillingMonthWhoseDueDateEqualsPaidAt() {
        Tenant tenant = TenantFixture.builder()
                .tenantId(10L)
                .userId(1L)
                .rentPrice(500000L)
                .paymentDay(8)
                .startDate(LocalDate.of(2026, 7, 1))
                .build();
        given(tenantRepository.findActiveByTenantIdForUpdate(10L)).willReturn(Optional.of(tenant));
        given(paymentRepository.findAllByUserIdAndTenantIdInAndBillingMonthBetweenAndDeletedAtIsNull(
                        1L, List.of(10L), LocalDate.of(2026, 7, 1), LocalDate.of(2026, 7, 1)))
                .willReturn(List.of());
        given(paymentRepository.saveAllAndFlush(any())).willAnswer(invocation -> {
            List<Payment> payments = invocation.getArgument(0);
            ReflectionTestUtils.setField(payments.getFirst(), "paymentId", 103L);
            return payments;
        });
        PaymentService paymentService = paymentService(INITIAL_PAYMENT_HISTORY_CLOCK);

        PaymentSettlementResponse response = paymentService.settleOverduePayments(
                1L, new SettleOverduePaymentsCommand(10L, LocalDate.of(2026, 7, 8)));

        assertThat(response.items()).singleElement().satisfies(payment -> {
            assertThat(payment.paymentId()).isEqualTo(103L);
            assertThat(payment.billingMonth()).isEqualTo(YearMonth.of(2026, 7));
            assertThat(payment.paidAt()).isEqualTo(LocalDate.of(2026, 7, 8));
            assertThat(payment.paymentSource()).isEqualTo(ExternalPaymentSource.MANUAL);
        });
        verify(eventPublisher).publishEvent(any(PaymentRecordedEvent.class));
    }

    @Test
    void settleOverduePaymentsIncludesFinalPostpaidBillingAfterContractEnd() {
        Tenant tenant = postpaidTenant();
        given(tenantRepository.findActiveByTenantIdForUpdate(10L)).willReturn(Optional.of(tenant));
        given(paymentRepository.findAllByUserIdAndTenantIdInAndBillingMonthBetweenAndDeletedAtIsNull(
                        1L, List.of(10L), LocalDate.of(2026, 7, 1), LocalDate.of(2026, 7, 1)))
                .willReturn(List.of());
        given(paymentRepository.saveAllAndFlush(any())).willAnswer(invocation -> {
            List<Payment> payments = invocation.getArgument(0);
            ReflectionTestUtils.setField(payments.getFirst(), "paymentId", 103L);
            return payments;
        });
        PaymentService paymentService = paymentService(Clock.fixed(Instant.parse("2026-08-10T00:00:00Z"), ZONE_ID));

        PaymentSettlementResponse response = paymentService.settleOverduePayments(
                1L, new SettleOverduePaymentsCommand(10L, LocalDate.of(2026, 8, 5)));

        assertThat(response.items()).singleElement().satisfies(payment -> {
            assertThat(payment.billingMonth()).isEqualTo(YearMonth.of(2026, 7));
            assertThat(payment.paidAt()).isEqualTo(LocalDate.of(2026, 8, 5));
        });
    }

    @Test
    void settleOverduePaymentsExcludesStartMonthWhoseDueDateIsBeforeContractStart() {
        Tenant tenant = TenantFixture.builder()
                .tenantId(10L)
                .userId(1L)
                .rentPrice(500000L)
                .paymentDay(10)
                .startDate(LocalDate.of(2026, 3, 22))
                .endDate(LocalDate.of(2026, 7, 31))
                .build();
        given(tenantRepository.findActiveByTenantIdForUpdate(10L)).willReturn(Optional.of(tenant));
        PaymentService paymentService = paymentService(INITIAL_PAYMENT_HISTORY_CLOCK);

        PaymentSettlementResponse response = paymentService.settleOverduePayments(
                1L, new SettleOverduePaymentsCommand(10L, LocalDate.of(2026, 4, 1)));

        assertThat(response.items()).isEmpty();
        verify(paymentRepository, never())
                .findAllByUserIdAndTenantIdInAndBillingMonthBetweenAndDeletedAtIsNull(any(), any(), any(), any());
        verify(paymentRepository, never()).saveAllAndFlush(any());
    }

    @Test
    void settleOverduePaymentsExcludesEndMonthWhoseDueDateIsAfterContractEnd() {
        Tenant tenant = TenantFixture.builder()
                .tenantId(10L)
                .userId(1L)
                .rentPrice(500000L)
                .paymentDay(20)
                .startDate(LocalDate.of(2026, 3, 1))
                .endDate(LocalDate.of(2026, 3, 15))
                .build();
        given(tenantRepository.findActiveByTenantIdForUpdate(10L)).willReturn(Optional.of(tenant));
        PaymentService paymentService = paymentService(INITIAL_PAYMENT_HISTORY_CLOCK);

        PaymentSettlementResponse response = paymentService.settleOverduePayments(
                1L, new SettleOverduePaymentsCommand(10L, LocalDate.of(2026, 3, 31)));

        assertThat(response.items()).isEmpty();
        verify(paymentRepository, never())
                .findAllByUserIdAndTenantIdInAndBillingMonthBetweenAndDeletedAtIsNull(any(), any(), any(), any());
        verify(paymentRepository, never()).saveAllAndFlush(any());
    }

    @Test
    void settleOverduePaymentsRejectsFuturePaidAt() {
        givenAccessibleTenant();
        PaymentService paymentService = paymentService(INITIAL_PAYMENT_HISTORY_CLOCK);

        assertThatThrownBy(() -> paymentService.settleOverduePayments(
                        1L, new SettleOverduePaymentsCommand(10L, LocalDate.of(2026, 7, 12))))
                .isInstanceOf(BusinessException.class)
                .extracting("errorCode")
                .isEqualTo(ErrorCode.PAYMENT_PAID_AT_IN_FUTURE);
        verify(paymentRepository, never()).saveAllAndFlush(any());
    }

    @Test
    void settleOverduePaymentsRejectsOtherUsersTenant() {
        given(tenantRepository.findActiveByTenantIdForUpdate(10L)).willReturn(Optional.of(tenant(10L, 2L)));
        PaymentService paymentService = paymentService(INITIAL_PAYMENT_HISTORY_CLOCK);

        assertThatThrownBy(() -> paymentService.settleOverduePayments(
                        1L, new SettleOverduePaymentsCommand(10L, LocalDate.of(2026, 7, 8))))
                .isInstanceOf(BusinessException.class)
                .extracting("errorCode")
                .isEqualTo(ErrorCode.TENANT_FORBIDDEN);
        verify(paymentRepository, never()).saveAllAndFlush(any());
    }

    @Test
    void settleOverduePaymentsConvertsBatchUniqueRaceToDuplicateError() {
        Tenant tenant = TenantFixture.builder()
                .tenantId(10L)
                .userId(1L)
                .rentPrice(500000L)
                .paymentDay(5)
                .startDate(LocalDate.of(2026, 7, 1))
                .build();
        given(tenantRepository.findActiveByTenantIdForUpdate(10L)).willReturn(Optional.of(tenant));
        given(paymentRepository.findAllByUserIdAndTenantIdInAndBillingMonthBetweenAndDeletedAtIsNull(
                        1L, List.of(10L), LocalDate.of(2026, 7, 1), LocalDate.of(2026, 7, 1)))
                .willReturn(List.of());
        given(paymentRepository.saveAllAndFlush(any()))
                .willThrow(new DataIntegrityViolationException(PAYMENT_DEDUP_INDEX_NAME));
        PaymentService paymentService = paymentService(INITIAL_PAYMENT_HISTORY_CLOCK);

        assertThatThrownBy(() -> paymentService.settleOverduePayments(
                        1L, new SettleOverduePaymentsCommand(10L, LocalDate.of(2026, 7, 8))))
                .isInstanceOf(BusinessException.class)
                .extracting("errorCode")
                .isEqualTo(ErrorCode.PAYMENT_DUPLICATED);
    }

    @Test
    void createInitialPaymentHistoryBackfillsEveryDueDateBeforeToday() {
        given(tenantRepository.findActiveByTenantIdForUpdate(10L))
                .willReturn(Optional.of(initialHistoryTenant(3, LocalDate.of(2026, 1, 1), null)));
        PaymentManager paymentManager = paymentManager(INITIAL_PAYMENT_HISTORY_CLOCK);

        paymentManager.createInitialPaymentHistory(1L, 10L);

        verify(paymentRepository).saveAllAndFlush(initialPaymentsCaptor.capture());
        List<Payment> savedPayments = initialPaymentsCaptor.getValue();
        assertThat(savedPayments).hasSize(7);
        assertThat(savedPayments)
                .extracting(Payment::getBillingMonth)
                .containsExactly(
                        LocalDate.of(2026, 1, 1),
                        LocalDate.of(2026, 2, 1),
                        LocalDate.of(2026, 3, 1),
                        LocalDate.of(2026, 4, 1),
                        LocalDate.of(2026, 5, 1),
                        LocalDate.of(2026, 6, 1),
                        LocalDate.of(2026, 7, 1));
        assertThat(savedPayments)
                .extracting(Payment::getPaidAt)
                .containsExactly(
                        LocalDate.of(2026, 1, 3),
                        LocalDate.of(2026, 2, 3),
                        LocalDate.of(2026, 3, 3),
                        LocalDate.of(2026, 4, 3),
                        LocalDate.of(2026, 5, 3),
                        LocalDate.of(2026, 6, 3),
                        LocalDate.of(2026, 7, 3));
        assertThat(savedPayments).allSatisfy(payment -> {
            assertThat(payment.getUserId()).isEqualTo(1L);
            assertThat(payment.getTenantId()).isEqualTo(10L);
            assertThat(payment.getAmount()).isEqualTo(500000L);
            assertThat(payment.getPaymentSource()).isEqualTo(PaymentSource.INITIALIZED);
        });
        verify(eventPublisher, never()).publishEvent(any(PaymentRecordedEvent.class));
    }

    @Test
    void createInitialPaymentHistoryClampsVeryOldContractToLatestOneHundredTwentyMonths() {
        given(tenantRepository.findActiveByTenantIdForUpdate(10L))
                .willReturn(Optional.of(initialHistoryTenant(1, LocalDate.of(1900, 1, 1), null)));
        PaymentManager paymentManager = paymentManager(INITIAL_PAYMENT_HISTORY_CLOCK);

        paymentManager.createInitialPaymentHistory(1L, 10L);

        verify(paymentRepository).saveAllAndFlush(initialPaymentsCaptor.capture());
        List<Payment> savedPayments = initialPaymentsCaptor.getValue();
        assertThat(savedPayments).hasSize(120);
        assertThat(savedPayments.getFirst().getBillingMonth()).isEqualTo(LocalDate.of(2016, 8, 1));
        assertThat(savedPayments.getLast().getBillingMonth()).isEqualTo(LocalDate.of(2026, 7, 1));
        assertThat(savedPayments).extracting(Payment::getBillingMonth).doesNotContain(LocalDate.of(2016, 7, 1));
    }

    @Test
    void createInitialPaymentHistoryExcludesCurrentMonthWhenDueDateIsAfterToday() {
        given(tenantRepository.findActiveByTenantIdForUpdate(10L))
                .willReturn(Optional.of(initialHistoryTenant(25, LocalDate.of(2026, 1, 1), null)));
        PaymentManager paymentManager = paymentManager(INITIAL_PAYMENT_HISTORY_CLOCK);

        paymentManager.createInitialPaymentHistory(1L, 10L);

        verify(paymentRepository).saveAllAndFlush(initialPaymentsCaptor.capture());
        List<Payment> savedPayments = initialPaymentsCaptor.getValue();
        assertThat(savedPayments).hasSize(6);
        assertThat(savedPayments)
                .extracting(Payment::getBillingMonth)
                .containsExactly(
                        LocalDate.of(2026, 1, 1),
                        LocalDate.of(2026, 2, 1),
                        LocalDate.of(2026, 3, 1),
                        LocalDate.of(2026, 4, 1),
                        LocalDate.of(2026, 5, 1),
                        LocalDate.of(2026, 6, 1));
        assertThat(savedPayments)
                .extracting(Payment::getPaidAt)
                .containsExactly(
                        LocalDate.of(2026, 1, 25),
                        LocalDate.of(2026, 2, 25),
                        LocalDate.of(2026, 3, 25),
                        LocalDate.of(2026, 4, 25),
                        LocalDate.of(2026, 5, 25),
                        LocalDate.of(2026, 6, 25));
    }

    @Test
    void createInitialPaymentHistoryExcludesCurrentMonthWhenDueDateEqualsToday() {
        given(tenantRepository.findActiveByTenantIdForUpdate(10L))
                .willReturn(Optional.of(initialHistoryTenant(19, LocalDate.of(2026, 2, 1), null)));
        PaymentManager paymentManager = paymentManager(PAYMENT_DAY_REGISTRATION_CLOCK);

        paymentManager.createInitialPaymentHistory(1L, 10L);

        verify(paymentRepository).saveAllAndFlush(initialPaymentsCaptor.capture());
        assertThat(initialPaymentsCaptor.getValue())
                .extracting(Payment::getBillingMonth)
                .containsExactly(
                        LocalDate.of(2026, 2, 1),
                        LocalDate.of(2026, 3, 1),
                        LocalDate.of(2026, 4, 1),
                        LocalDate.of(2026, 5, 1),
                        LocalDate.of(2026, 6, 1));
    }

    @Test
    void createInitialPaymentHistoryDoesNotInitializeContractStartingOnPaymentDay() {
        given(tenantRepository.findActiveByTenantIdForUpdate(10L))
                .willReturn(Optional.of(initialHistoryTenant(19, LocalDate.of(2026, 7, 19), null)));
        PaymentManager paymentManager = paymentManager(PAYMENT_DAY_REGISTRATION_CLOCK);

        paymentManager.createInitialPaymentHistory(1L, 10L);

        verify(paymentRepository, never()).saveAllAndFlush(any());
        verify(eventPublisher, never()).publishEvent(any(PaymentRecordedEvent.class));
    }

    @Test
    void createInitialPaymentHistoryExcludesMonthEndClampedDueDateWhenItEqualsToday() {
        given(tenantRepository.findActiveByTenantIdForUpdate(10L))
                .willReturn(Optional.of(initialHistoryTenant(31, LocalDate.of(2026, 2, 1), null)));
        Clock monthEndClock = Clock.fixed(Instant.parse("2026-02-28T00:00:00Z"), ZONE_ID);
        PaymentManager paymentManager = paymentManager(monthEndClock);

        paymentManager.createInitialPaymentHistory(1L, 10L);

        verify(paymentRepository, never()).saveAllAndFlush(any());
        verify(eventPublisher, never()).publishEvent(any(PaymentRecordedEvent.class));
    }

    @Test
    void createInitialPaymentHistorySkipsDueDatesOutsideContractPeriod() {
        given(tenantRepository.findActiveByTenantIdForUpdate(10L))
                .willReturn(Optional.of(initialHistoryTenant(3, LocalDate.of(2026, 1, 4), LocalDate.of(2026, 5, 2))));
        PaymentManager paymentManager = paymentManager(INITIAL_PAYMENT_HISTORY_CLOCK);

        paymentManager.createInitialPaymentHistory(1L, 10L);

        verify(paymentRepository).saveAllAndFlush(initialPaymentsCaptor.capture());
        assertThat(initialPaymentsCaptor.getValue())
                .extracting(Payment::getPaidAt)
                .containsExactly(LocalDate.of(2026, 2, 3), LocalDate.of(2026, 3, 3), LocalDate.of(2026, 4, 3));
    }

    @Test
    void updatePaymentChangesOnlyProvidedFields() {
        // 금액만 고치는 수정은 저장된 납부의 임차인을 findById로 찾는다. 활성 임차인 조회를 요구하지 않으므로
        // 삭제된 임차인의 보존 납부도 총액과 배분을 함께 고칠 수 있다.
        Payment payment = payment(100L, 10L);
        given(paymentRepository.findByPaymentIdAndDeletedAtIsNull(100L)).willReturn(Optional.of(payment));
        given(tenantRepository.findByTenantIdForUpdate(10L)).willReturn(Optional.of(tenant(10L, 1L)));
        doReturn(TenantBillingPolicy.builder()
                        .tenantId(10L)
                        .effectiveFromMonth(LocalDate.of(2026, 5, 1))
                        .rentPrice(500_000L)
                        .maintenanceFee(0L)
                        .paymentDay(5)
                        .build())
                .when(tenantBillingPolicyManager)
                .getBillingPolicy(10L, YearMonth.of(2026, 5));
        PaymentService paymentService = paymentService();
        UpdatePaymentCommand request =
                new UpdatePaymentCommand(null, null, 480000L, null, null, ExternalPaymentSource.BANK_AUTO);

        PaymentResponse response = paymentService.updatePayment(1L, 100L, request);

        assertThat(response.paymentId()).isEqualTo(100L);
        assertThat(response.billingMonth()).isEqualTo(YearMonth.of(2026, 5));
        assertThat(response.paidAt()).isEqualTo(LocalDate.of(2026, 5, 5));
        assertThat(response.amount()).isEqualTo(480000L);
        assertThat(response.rentAmount()).isEqualTo(480000L);
        assertThat(response.maintenanceAmount()).isZero();
        assertThat(response.paymentSource()).isEqualTo(ExternalPaymentSource.BANK_AUTO);
        verify(tenantRepository, never()).findByTenantIdAndDeletedAtIsNull(any());
    }

    @Test
    void updatePaymentKeepsServiceMonthWhenOnlyPaidAtChanges() {
        Payment payment = PaymentFixture.builder()
                .paymentId(100L)
                .userId(1L)
                .tenantId(10L)
                .billingMonth(LocalDate.of(2026, 7, 1))
                .paidAt(LocalDate.of(2026, 8, 5))
                .amount(200_000L)
                .paymentSource(PaymentSource.MANUAL)
                .build();
        given(paymentRepository.findByPaymentIdAndDeletedAtIsNull(100L)).willReturn(Optional.of(payment));
        PaymentService paymentService = paymentService(Clock.fixed(Instant.parse("2026-09-10T00:00:00Z"), ZONE_ID));

        PaymentResponse response = paymentService.updatePayment(
                1L, 100L, new UpdatePaymentCommand(null, LocalDate.of(2026, 9, 3), null, null, null, null));

        assertThat(response.billingMonth()).isEqualTo(YearMonth.of(2026, 7));
        assertThat(response.paidAt()).isEqualTo(LocalDate.of(2026, 9, 3));
        verify(tenantRepository, never()).findByTenantIdAndDeletedAtIsNull(any());
        verify(paymentRepository, never()).flush();
    }

    @Test
    void updatePaymentUsesRequestedServiceMonthIndependentlyOfPaidAtMonth() {
        Payment payment = PaymentFixture.builder()
                .paymentId(100L)
                .userId(1L)
                .tenantId(10L)
                .billingMonth(LocalDate.of(2026, 7, 1))
                .paidAt(LocalDate.of(2026, 8, 5))
                .amount(200_000L)
                .paymentSource(PaymentSource.MANUAL)
                .build();
        Tenant tenant = TenantFixture.builder()
                .tenantId(10L)
                .userId(1L)
                .rentPrice(500_000L)
                .paymentDay(5)
                .billingTiming(BillingTiming.POSTPAID)
                .startDate(LocalDate.of(2026, 1, 1))
                .build();
        given(paymentRepository.findByPaymentIdAndDeletedAtIsNull(100L)).willReturn(Optional.of(payment));
        given(tenantRepository.findActiveByTenantIdForUpdate(10L)).willReturn(Optional.of(tenant));
        given(tenantBillingPolicyManager.getBillingPolicy(10L, YearMonth.of(2026, 8)))
                .willReturn(postpaidPolicy(YearMonth.of(2026, 8)));
        given(paymentRepository.existsByTenantIdAndBillingMonthAndDeletedAtIsNull(10L, LocalDate.of(2026, 8, 1)))
                .willReturn(false);
        PaymentService paymentService = paymentService(Clock.fixed(Instant.parse("2026-09-10T00:00:00Z"), ZONE_ID));

        PaymentResponse response = paymentService.updatePayment(
                1L,
                100L,
                new UpdatePaymentCommand(
                        YearMonth.of(2026, 8),
                        LocalDate.of(2026, 9, 3),
                        300_000L,
                        null,
                        null,
                        ExternalPaymentSource.MANUAL));

        assertThat(response.billingMonth()).isEqualTo(YearMonth.of(2026, 8));
        assertThat(response.paidAt()).isEqualTo(LocalDate.of(2026, 9, 3));
        verify(paymentRepository).flush();
    }

    @Test
    void updatePaymentChangesBillingMonthFromYearMonth() {
        Payment payment = payment(100L, 10L);
        given(paymentRepository.findByPaymentIdAndDeletedAtIsNull(100L)).willReturn(Optional.of(payment));
        givenAccessibleTenant();
        given(paymentRepository.existsByTenantIdAndBillingMonthAndDeletedAtIsNull(10L, LocalDate.of(2026, 4, 1)))
                .willReturn(false);
        PaymentService paymentService = paymentService();
        UpdatePaymentCommand request = new UpdatePaymentCommand(YearMonth.of(2026, 4), null, null, null, null, null);

        PaymentResponse response = paymentService.updatePayment(1L, 100L, request);

        assertThat(response.billingMonth()).isEqualTo(YearMonth.of(2026, 4));
        verify(paymentRepository).existsByTenantIdAndBillingMonthAndDeletedAtIsNull(10L, LocalDate.of(2026, 4, 1));
        verify(paymentRepository).flush();
    }

    @Test
    void updatePaymentConvertsUniqueIndexRaceToDuplicateError() {
        Payment payment = payment(100L, 10L);
        given(paymentRepository.findByPaymentIdAndDeletedAtIsNull(100L)).willReturn(Optional.of(payment));
        givenAccessibleTenant();
        given(paymentRepository.existsByTenantIdAndBillingMonthAndDeletedAtIsNull(10L, LocalDate.of(2026, 4, 1)))
                .willReturn(false);
        doThrow(new DataIntegrityViolationException(PAYMENT_DEDUP_INDEX_NAME))
                .when(paymentRepository)
                .flush();
        PaymentService paymentService = paymentService();
        UpdatePaymentCommand request = new UpdatePaymentCommand(YearMonth.of(2026, 4), null, null, null, null, null);

        assertThatThrownBy(() -> paymentService.updatePayment(1L, 100L, request))
                .isInstanceOf(BusinessException.class)
                .extracting("errorCode")
                .isEqualTo(ErrorCode.PAYMENT_DUPLICATED);
    }

    @Test
    void updatePaymentRejectsBillingMonthChangedOutsideContract() {
        Payment payment = payment(100L, 10L);
        given(paymentRepository.findByPaymentIdAndDeletedAtIsNull(100L)).willReturn(Optional.of(payment));
        givenAccessibleTenant();
        PaymentService paymentService = paymentService();
        UpdatePaymentCommand request = new UpdatePaymentCommand(YearMonth.of(2026, 3), null, null, null, null, null);

        assertThatThrownBy(() -> paymentService.updatePayment(1L, 100L, request))
                .isInstanceOf(BusinessException.class)
                .extracting("errorCode")
                .isEqualTo(ErrorCode.TENANT_BILLING_MONTH_OUTSIDE_CONTRACT);
        verify(paymentRepository, never()).existsByTenantIdAndBillingMonthAndDeletedAtIsNull(any(), any());
    }

    @Test
    void updatePaymentRejectsOtherUsersPayment() {
        Payment payment = PaymentFixture.builder()
                .paymentId(100L)
                .userId(2L)
                .tenantId(10L)
                .build();
        given(paymentRepository.findByPaymentIdAndDeletedAtIsNull(100L)).willReturn(Optional.of(payment));
        PaymentService paymentService = paymentService();
        UpdatePaymentCommand request = new UpdatePaymentCommand(null, null, 480000L, null, null, null);

        assertThatThrownBy(() -> paymentService.updatePayment(1L, 100L, request))
                .isInstanceOf(BusinessException.class)
                .extracting("errorCode")
                .isEqualTo(ErrorCode.PAYMENT_FORBIDDEN);
    }

    private PaymentService paymentService() {
        return paymentService(CLOCK);
    }

    private PaymentService paymentService(Clock clock) {
        return new PaymentService(new PaymentReader(paymentRepository, tenantRepository), paymentManager(clock));
    }

    /** 임차인 등록이 직접 호출하는 초기 납부 이력 생성은 구현 단계를 그대로 검증한다. */
    private PaymentManager paymentManager(Clock clock) {
        PaymentAllocationPolicy paymentAllocationPolicy = new PaymentAllocationPolicy();
        return new PaymentManager(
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
                clock);
    }

    private Pageable sortedPaymentPageable(int page, int size) {
        return PageRequest.of(page, size, PAYMENT_SORT);
    }

    private void givenAccessibleTenant() {
        given(tenantRepository.findActiveByTenantIdForUpdate(10L)).willReturn(Optional.of(tenant(10L, 1L)));
    }

    private CreatePaymentCommand createPaymentRequest(Long tenantId, YearMonth billingMonth, LocalDate paidAt) {
        return new CreatePaymentCommand(
                tenantId, billingMonth, paidAt, 500_000L, null, null, ExternalPaymentSource.MANUAL);
    }

    private Tenant tenant(Long tenantId, Long userId) {
        return TenantFixture.builder()
                .tenantId(tenantId)
                .userId(userId)
                .name("홍길동")
                .phone("010-1234-5678")
                .rentPrice(500000L)
                .paymentDay(5)
                .startDate(LocalDate.of(2026, 4, 1))
                .build();
    }

    private Tenant initialHistoryTenant(int paymentDay, LocalDate startDate, LocalDate endDate) {
        return TenantFixture.builder()
                .tenantId(10L)
                .userId(1L)
                .rentPrice(500000L)
                .paymentDay(paymentDay)
                .startDate(startDate)
                .endDate(endDate)
                .build();
    }

    private Tenant postpaidTenant() {
        return TenantFixture.builder()
                .tenantId(10L)
                .userId(1L)
                .rentPrice(500_000L)
                .paymentDay(5)
                .billingTiming(BillingTiming.POSTPAID)
                .startDate(LocalDate.of(2026, 7, 1))
                .endDate(LocalDate.of(2026, 7, 31))
                .build();
    }

    private TenantBillingPolicy postpaidPolicy(YearMonth effectiveFromMonth) {
        return TenantBillingPolicy.builder()
                .tenantId(10L)
                .effectiveFromMonth(effectiveFromMonth.atDay(1))
                .rentPrice(500_000L)
                .maintenanceFee(0L)
                .paymentDay(5)
                .billingTiming(BillingTiming.POSTPAID)
                .build();
    }

    private Payment payment(Long paymentId, Long tenantId) {
        return PaymentFixture.builder()
                .paymentId(paymentId)
                .userId(1L)
                .tenantId(tenantId)
                .billingMonth(LocalDate.of(2026, 5, 1))
                .paidAt(LocalDate.of(2026, 5, 5))
                .build();
    }
}
