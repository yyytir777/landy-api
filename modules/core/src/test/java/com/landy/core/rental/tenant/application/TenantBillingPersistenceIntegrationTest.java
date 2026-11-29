package com.landy.core.rental.tenant.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.BDDMockito.willReturn;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.YearMonth;
import java.time.ZoneId;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.annotation.Transactional;

import com.landy.core.fixture.CoreIntegrationTestApplication;
import com.landy.core.fixture.TenantCommandFixture;
import com.landy.core.rental.payment.domain.entity.Payment;
import com.landy.core.rental.payment.domain.type.PaymentSource;
import com.landy.core.rental.payment.infra.persistence.PaymentRepository;
import com.landy.core.rental.property.domain.entity.Property;
import com.landy.core.rental.property.infra.persistence.PropertyRepository;
import com.landy.core.rental.room.domain.entity.Room;
import com.landy.core.rental.room.infra.persistence.RoomRepository;
import com.landy.core.rental.tenant.domain.entity.Tenant;
import com.landy.core.rental.tenant.infra.persistence.TenantRepository;
import com.landy.core.user.domain.entity.User;
import com.landy.core.user.domain.type.OAuthProvider;
import com.landy.core.user.domain.type.UserStatus;
import com.landy.core.user.infra.persistence.UserRepository;
import com.landy.usecases.global.application.query.PageQuery;
import com.landy.usecases.global.exception.BusinessException;
import com.landy.usecases.global.exception.ErrorCode;
import com.landy.usecases.rental.application.RentalQueryUseCase;
import com.landy.usecases.rental.application.dto.RentalCalendarResponse;
import com.landy.usecases.rental.payment.application.PaymentUseCase;
import com.landy.usecases.rental.payment.application.dto.CreatePaymentCommand;
import com.landy.usecases.rental.payment.application.dto.CreatePaymentsCommand;
import com.landy.usecases.rental.payment.application.dto.CreatePaymentsResponse;
import com.landy.usecases.rental.payment.application.dto.UpdatePaymentCommand;
import com.landy.usecases.rental.payment.application.type.ExternalPaymentSource;
import com.landy.usecases.rental.tenant.application.TenantBillingQueryUseCase;
import com.landy.usecases.rental.tenant.application.TenantUseCase;
import com.landy.usecases.rental.tenant.application.dto.TenantBillingListResponse;
import com.landy.usecases.rental.tenant.application.dto.TenantBillingRow;
import com.landy.usecases.rental.tenant.application.dto.TenantCollectionResponse;
import com.landy.usecases.rental.tenant.application.dto.TenantSummaryResponse;
import com.landy.usecases.rental.tenant.application.dto.UpdateTenantCommand;
import com.landy.usecases.rental.tenant.application.type.ExternalTenantCollectionStatus;

/** 실제 납부 수정·삭제·재등록과 계약 기간·소유권을 청구 조회에 결합하는 동작을 검증한다. */
@SpringBootTest(
        classes = CoreIntegrationTestApplication.class,
        webEnvironment = SpringBootTest.WebEnvironment.NONE,
        properties = "spring.config.import=classpath:landy-runtime.yml,classpath:landy-test.yml")
@ActiveProfiles({"test", "core-integration-test"})
@Transactional
class TenantBillingPersistenceIntegrationTest {

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private PropertyRepository propertyRepository;

    @Autowired
    private RoomRepository roomRepository;

    @Autowired
    private TenantRepository tenantRepository;

    @Autowired
    private PaymentRepository paymentRepository;

    @Autowired
    private TenantUseCase tenantUseCase;

    @Autowired
    private TenantBillingQueryUseCase tenantBillingQueryUseCase;

    @Autowired
    private PaymentUseCase paymentUseCase;

    @Autowired
    private RentalQueryUseCase rentalQueryUseCase;

    @MockitoBean
    private Clock clock;

    private Long userId;
    private Long propertyId;
    private Long tenantId;
    private Long paymentId;

    @BeforeEach
    void setUp() {
        willReturn(Instant.parse("2026-07-10T03:00:00Z")).given(clock).instant();
        willReturn(ZoneId.of("Asia/Seoul")).given(clock).getZone();
        User user = userRepository.save(User.builder()
                .email(UUID.randomUUID() + "@example.com")
                .provider(OAuthProvider.GOOGLE)
                .userStatus(UserStatus.VERIFIED)
                .build());
        userId = user.getUserId();
        Property property = propertyRepository.save(Property.create(userId, "서초 빌라", null));
        propertyId = property.getPropertyId();
        Room first = roomRepository.save(
                Room.builder().userId(userId).propertyId(propertyId).name("101").build());
        Room second = roomRepository.save(
                Room.builder().userId(userId).propertyId(propertyId).name("102").build());
        Tenant tenant = tenantRepository.save(Tenant.builder()
                .userId(userId)
                .propertyId(propertyId)
                .roomId(first.getRoomId())
                .name("홍길동")
                .phone("010-1234-5678")
                .rentPrice(1000000L)
                .depositAmount(20000000L)
                .paymentDay(5)
                .startDate(LocalDate.of(2026, 6, 1))
                .endDate(LocalDate.of(2027, 5, 28))
                .build());
        tenantId = tenant.getTenantId();
        tenantRepository.save(Tenant.builder()
                .userId(userId)
                .propertyId(propertyId)
                .roomId(second.getRoomId())
                .name("김임대")
                .phone("010-9999-8888")
                .rentPrice(500000L)
                .depositAmount(10000000L)
                .paymentDay(20)
                .startDate(LocalDate.of(2026, 6, 1))
                .build());
        Payment payment = paymentRepository.save(Payment.builder()
                .userId(userId)
                .tenantId(tenantId)
                .billingMonth(LocalDate.of(2026, 7, 1))
                .paidAt(LocalDate.of(2026, 7, 8))
                .amount(400000L)
                .rentAmount(400000L)
                .maintenanceAmount(0L)
                .paymentSource(PaymentSource.MANUAL)
                .build());
        paymentId = payment.getPaymentId();
    }

    @Test
    void calendarMatchesInstallmentSummaryAndScopesActiveContracts() {
        YearMonth month = YearMonth.of(2026, 7);
        TenantSummaryResponse summary = tenantBillingQueryUseCase.getTenantSummary(userId, tenantId, month);
        Property anotherProperty = propertyRepository.save(Property.create(userId, "다른 건물", null));
        Room anotherRoom = roomRepository.save(Room.builder()
                .userId(userId)
                .propertyId(anotherProperty.getPropertyId())
                .name("201")
                .build());
        Tenant anotherTenant = tenantRepository.save(Tenant.builder()
                .userId(userId)
                .propertyId(anotherProperty.getPropertyId())
                .roomId(anotherRoom.getRoomId())
                .name("다른 건물 임차인")
                .phone("010-1234-5678")
                .rentPrice(300000L)
                .paymentDay(5)
                .startDate(LocalDate.of(2026, 6, 1))
                .build());
        User otherOwner = userRepository.save(User.builder()
                .email(UUID.randomUUID() + "@example.com")
                .provider(OAuthProvider.GOOGLE)
                .userStatus(UserStatus.VERIFIED)
                .build());
        Property foreignProperty = propertyRepository.save(Property.create(otherOwner.getUserId(), "타인 건물", null));
        Room foreignRoom = roomRepository.save(Room.builder()
                .userId(otherOwner.getUserId())
                .propertyId(foreignProperty.getPropertyId())
                .name("301")
                .build());
        Tenant foreignTenant = tenantRepository.save(Tenant.builder()
                .userId(otherOwner.getUserId())
                .propertyId(foreignProperty.getPropertyId())
                .roomId(foreignRoom.getRoomId())
                .name("타인 임차인")
                .phone("010-9999-8888")
                .rentPrice(700000L)
                .paymentDay(5)
                .startDate(LocalDate.of(2026, 6, 1))
                .build());
        RentalCalendarResponse calendar = rentalQueryUseCase.getCalendar(userId, month, propertyId);
        assertThat(calendar.items())
                .hasSize(2)
                .allSatisfy(event -> assertThat(event.propertyId()).isEqualTo(propertyId));
        assertThat(calendar.items())
                .filteredOn(event -> event.tenantId().equals(tenantId))
                .singleElement()
                .satisfies(event -> {
                    assertThat(event.billingMonth()).isEqualTo(month);
                    assertThat(event.billing().rentAmount()).isEqualTo(summary.rentAmount());
                    assertThat(event.billing().maintenanceFee()).isEqualTo(summary.maintenanceFee());
                    assertThat(event.billing().totalMonthlyCharge()).isEqualTo(summary.totalMonthlyCharge());
                    assertThat(event.billing().paidAmount()).isEqualTo(summary.paidAmount());
                    assertThat(event.billing().remainingAmount()).isEqualTo(summary.remainingAmount());
                    assertThat(event.billing().status()).isEqualTo(summary.status());
                    assertThat(event.eventDate()).isEqualTo(summary.paymentDueDate());
                });
        assertThat(rentalQueryUseCase.getCalendar(userId, month, null).items())
                .extracting(RentalCalendarResponse.Event::tenantId)
                .contains(tenantId, anotherTenant.getTenantId())
                .doesNotContain(foreignTenant.getTenantId());
        assertError(
                () -> rentalQueryUseCase.getCalendar(userId, month, foreignProperty.getPropertyId()),
                ErrorCode.PROPERTY_FORBIDDEN);
        tenantUseCase.deleteTenant(userId, tenantId);
        assertThat(rentalQueryUseCase.getCalendar(userId, month, propertyId).items())
                .extracting(RentalCalendarResponse.Event::tenantId)
                .doesNotContain(tenantId);
        anotherProperty.markDeleted(LocalDateTime.of(2026, 7, 10, 12, 0));
        propertyRepository.flush();
        assertError(
                () -> rentalQueryUseCase.getCalendar(userId, month, anotherProperty.getPropertyId()),
                ErrorCode.PROPERTY_NOT_FOUND);
    }

    @Test
    void billingHistoryReflectsPartialCollectionAndPaymentEdits() {
        Tenant tenant = tenantRepository.findById(tenantId).orElseThrow();
        tenant.update(null, null, null, 100000L, null, null, null, null, false, null);
        tenantRepository.flush();
        TenantBillingListResponse original = history(10);
        assertThat(original.items()).hasSize(2);
        TenantBillingRow unpaid = original.items().get(1);
        assertThat(unpaid.billingMonth()).isEqualTo(YearMonth.of(2026, 6));
        assertThat(unpaid.payment()).isNull();
        assertThat(unpaid.billing().totalMonthlyCharge()).isEqualTo(1100000L);
        assertThat(unpaid.billing().remainingAmount()).isEqualTo(1100000L);
        com.landy.usecases.rental.payment.application.dto.PaymentResponse createdPayment = paymentUseCase.createPayment(
                userId,
                new CreatePaymentCommand(
                        tenantId,
                        YearMonth.of(2026, 6),
                        LocalDate.of(2026, 6, 7),
                        400000L,
                        350000L,
                        50000L,
                        ExternalPaymentSource.MANUAL));
        Long created = createdPayment.paymentId();
        TenantBillingRow partial = history(10).items().get(1);
        assertThat(partial.payment().paymentId()).isEqualTo(created);
        assertThat(partial.payment().paidAt()).isEqualTo(LocalDate.of(2026, 6, 7));
        assertThat(partial.payment().amount()).isEqualTo(400000L);
        assertThat(partial.payment().rentAmount()).isEqualTo(350000L);
        assertThat(partial.payment().maintenanceAmount()).isEqualTo(50000L);
        assertThat(partial.billing().rentAmount()).isEqualTo(1000000L);
        assertThat(partial.billing().maintenanceFee()).isEqualTo(100000L);
        assertThat(partial.billing().paidAmount()).isEqualTo(400000L);
        assertThat(partial.billing().remainingAmount()).isEqualTo(700000L);
        paymentUseCase.updatePayment(
                userId,
                created,
                new UpdatePaymentCommand(null, LocalDate.of(2026, 6, 9), 900000L, 825000L, 75000L, null));
        TenantBillingRow updated = history(10).items().get(1);
        assertThat(updated.payment().paymentId()).isEqualTo(created);
        assertThat(updated.payment().paidAt()).isEqualTo(LocalDate.of(2026, 6, 9));
        assertThat(updated.payment().amount()).isEqualTo(900000L);
        assertThat(updated.payment().rentAmount()).isEqualTo(825000L);
        assertThat(updated.payment().maintenanceAmount()).isEqualTo(75000L);
        assertThat(updated.payment().paymentSource()).isEqualTo(ExternalPaymentSource.MANUAL);
        assertThat(updated.billing().rentAmount()).isEqualTo(1000000L);
        assertThat(updated.billing().maintenanceFee()).isEqualTo(100000L);
        assertThat(updated.billing().totalMonthlyCharge()).isEqualTo(1100000L);
        assertThat(updated.billing().paidAmount()).isEqualTo(900000L);
        assertThat(updated.billing().remainingAmount()).isEqualTo(200000L);
    }

    @Test
    void billingHistorySurvivesActualPaymentDeletionAndRecreation() {
        paymentUseCase.deletePayment(userId, paymentId);
        TenantBillingRow unpaid = history(1).items().getFirst();
        assertThat(unpaid.billingMonth()).isEqualTo(YearMonth.of(2026, 7));
        assertThat(unpaid.payment()).isNull();
        assertThat(unpaid.billing().remainingAmount()).isEqualTo(1000000L);
        com.landy.usecases.rental.payment.application.dto.PaymentResponse replacementPayment =
                paymentUseCase.createPayment(
                        userId,
                        new CreatePaymentCommand(
                                tenantId,
                                YearMonth.of(2026, 7),
                                LocalDate.of(2026, 7, 10),
                                1000000L,
                                null,
                                null,
                                ExternalPaymentSource.MANUAL));
        Long replacement = replacementPayment.paymentId();
        assertThat(replacement).isNotEqualTo(paymentId);
        assertThat(paymentRepository.findById(paymentId).orElseThrow().getDeletedAt())
                .isNotNull();
        TenantBillingRow paid = history(1).items().getFirst();
        assertThat(paid.payment().paymentId()).isEqualTo(replacement);
        assertThat(paid.billing().remainingAmount()).isZero();
        assertThat(paid.billing().status()).isEqualTo(ExternalTenantCollectionStatus.PAID);

        Long nextPaymentId = paymentUseCase
                .createPayment(
                        userId,
                        new CreatePaymentCommand(
                                tenantId,
                                YearMonth.of(2026, 8),
                                LocalDate.of(2026, 7, 10),
                                1000000L,
                                null,
                                null,
                                ExternalPaymentSource.MANUAL))
                .paymentId();
        assertThat(history(10).items().getFirst().payment().paymentId()).isEqualTo(nextPaymentId);
        paymentUseCase.deletePayment(userId, nextPaymentId);

        TenantBillingListResponse includingNext =
                tenantBillingQueryUseCase.getBillings(userId, tenantId, new PageQuery(0, 10), true);
        assertThat(includingNext.items())
                .extracting(TenantBillingRow::billingMonth)
                .containsExactly(YearMonth.of(2026, 8), YearMonth.of(2026, 7), YearMonth.of(2026, 6));
        assertThat(includingNext.items().getFirst().payment()).isNull();
        assertThat(includingNext.items().getFirst().billing().remainingAmount()).isEqualTo(1000000L);
        assertThat(includingNext.items().getFirst().billing().status())
                .isEqualTo(ExternalTenantCollectionStatus.SCHEDULED);
        assertThat(history(10).items())
                .extracting(TenantBillingRow::billingMonth)
                .containsExactly(YearMonth.of(2026, 7), YearMonth.of(2026, 6));
    }

    @Test
    void batchCreationIgnoresSoftDeletedPaymentOfSameMonth() {
        paymentUseCase.deletePayment(userId, paymentId);

        CreatePaymentsResponse response = paymentUseCase.createPayments(
                userId,
                new CreatePaymentsCommand(List.of(new CreatePaymentCommand(
                        tenantId,
                        YearMonth.of(2026, 7),
                        LocalDate.of(2026, 7, 10),
                        1000000L,
                        null,
                        null,
                        ExternalPaymentSource.MANUAL))));

        assertThat(response.items()).singleElement().satisfies(created -> {
            assertThat(created.tenantId()).isEqualTo(tenantId);
            assertThat(created.billingMonth()).isEqualTo(YearMonth.of(2026, 7));
            assertThat(created.paymentId()).isNotEqualTo(paymentId);
        });
        assertThat(paymentRepository.findById(paymentId).orElseThrow().getDeletedAt())
                .isNotNull();
    }

    @Test
    void summaryAndCollectionKeepDifferentMonthlyAndAccumulatedStatuses() {
        TenantSummaryResponse summary =
                tenantBillingQueryUseCase.getTenantSummary(userId, tenantId, YearMonth.of(2026, 7));
        assertThat(summary.tenantId()).isEqualTo(tenantId);
        assertThat(summary.billingMonth()).isEqualTo("2026-07");
        assertThat(summary.calculatedAt()).isEqualTo(LocalDateTime.of(2026, 7, 10, 12, 0));
        assertThat(summary.status()).isEqualTo(ExternalTenantCollectionStatus.UNPAID);
        assertThat(summary.depositAmount()).isEqualTo(20000000L);
        assertThat(summary.rentAmount()).isEqualTo(1000000L);
        assertThat(summary.paidAmount()).isEqualTo(400000L);
        assertThat(summary.remainingAmount()).isEqualTo(600000L);
        assertThat(summary.statusAmount()).isEqualTo(600000L);
        TenantCollectionResponse collection = tenantBillingQueryUseCase.getTenantCollection(userId, tenantId);
        assertThat(collection.status()).isEqualTo(ExternalTenantCollectionStatus.OVERDUE);
        assertThat(collection.outstandingAmount()).isEqualTo(1600000L);
        assertThat(collection.overdueAmount()).isEqualTo(1600000L);
        assertThat(collection.unpaidAmount()).isZero();
        assertThat(collection.outstandingMonthCount()).isEqualTo(2);
        assertThat(collection.overdueDays()).isEqualTo(35);
        assertThat(collection.outstandingBillings())
                .extracting(row -> row.billingMonth())
                .containsExactly("2026-06", "2026-07");
        assertThat(collection.outstandingBillings().getFirst().status())
                .isEqualTo(ExternalTenantCollectionStatus.OVERDUE);
        assertThat(collection.outstandingBillings().getFirst().paymentDueDate()).isEqualTo(LocalDate.of(2026, 6, 5));
        assertThat(collection.outstandingBillings().getFirst().totalMonthlyCharge())
                .isEqualTo(1000000L);
        assertThat(collection.outstandingBillings().getFirst().remainingAmount())
                .isEqualTo(1000000L);
        assertThat(collection.outstandingBillings().get(1).status()).isEqualTo(ExternalTenantCollectionStatus.UNPAID);
        assertThat(collection.outstandingBillings().get(1).paidAmount()).isEqualTo(400000L);
        assertThat(collection.outstandingBillings().get(1).remainingAmount()).isEqualTo(600000L);
    }

    @Test
    void availabilityUsesInclusiveDatesOpenEndedContractsAndExcludedTenant() {
        assertThat(tenantUseCase
                        .getRoomAvailability(userId, propertyId, "101", LocalDate.of(2027, 5, 28), null, null)
                        .available())
                .isFalse();
        assertThat(tenantUseCase
                        .getRoomAvailability(userId, propertyId, "101", LocalDate.of(2027, 5, 29), null, null)
                        .available())
                .isTrue();
        assertThat(tenantUseCase
                        .getRoomAvailability(userId, propertyId, "102", LocalDate.of(2030, 1, 1), null, null)
                        .available())
                .isFalse();
        assertThat(tenantUseCase
                        .getRoomAvailability(
                                userId,
                                propertyId,
                                "101",
                                LocalDate.of(2026, 6, 1),
                                LocalDate.of(2027, 5, 28),
                                tenantId)
                        .available())
                .isTrue();
        // 기존 계약 시작일 전날에 끝나는 요청은 비어 있다: 요청 종료일을 상한으로 쓴다.
        assertThat(tenantUseCase
                        .getRoomAvailability(
                                userId, propertyId, "101", LocalDate.of(2026, 1, 1), LocalDate.of(2026, 5, 31), null)
                        .available())
                .isTrue();
        // 기존 계약 시작일 당일에 끝나는 요청은 겹친다: 시작일 경계도 포함한다.
        assertThat(tenantUseCase
                        .getRoomAvailability(
                                userId, propertyId, "101", LocalDate.of(2026, 1, 1), LocalDate.of(2026, 6, 1), null)
                        .available())
                .isFalse();
        // 종료일 없는 요청은 앞으로 계속 이어지므로 나중에 시작하는 계약과 겹친다.
        assertThat(tenantUseCase
                        .getRoomAvailability(userId, propertyId, "101", LocalDate.of(2026, 1, 1), null, null)
                        .available())
                .isFalse();
        assertError(
                () -> tenantUseCase.getRoomAvailability(
                        userId, propertyId, "101", LocalDate.of(2027, 6, 1), LocalDate.of(2027, 5, 31), null),
                ErrorCode.TENANT_CONTRACT_DATE_INVALID);
    }

    @Test
    void availabilityRejectsOtherOwnersPropertyAndExcludedTenant() {
        User otherUser = userRepository.save(User.builder()
                .email(UUID.randomUUID() + "@example.com")
                .provider(OAuthProvider.GOOGLE)
                .userStatus(UserStatus.VERIFIED)
                .build());
        Property otherProperty = propertyRepository.save(Property.create(otherUser.getUserId(), "타인 건물", null));
        Tenant otherTenant = tenantRepository.save(Tenant.builder()
                .userId(otherUser.getUserId())
                .propertyId(otherProperty.getPropertyId())
                .roomId(9L)
                .name("타인 임차인")
                .phone("010-1111-2222")
                .rentPrice(500000L)
                .depositAmount(10000000L)
                .paymentDay(20)
                .startDate(LocalDate.of(2026, 6, 1))
                .build());
        assertError(
                () -> tenantUseCase.getRoomAvailability(
                        userId, otherProperty.getPropertyId(), "999", LocalDate.of(2026, 6, 1), null, null),
                ErrorCode.PROPERTY_FORBIDDEN);
        assertError(
                () -> tenantUseCase.getRoomAvailability(
                        userId, propertyId, "101", LocalDate.of(2026, 6, 1), null, otherTenant.getTenantId()),
                ErrorCode.TENANT_FORBIDDEN);
    }

    @Test
    void clearingEndDatePersistsAndContractOutsideBillingMonthIsRejected() {
        assertError(
                () -> tenantBillingQueryUseCase.getTenantSummary(userId, tenantId, YearMonth.of(2026, 5)),
                ErrorCode.TENANT_BILLING_MONTH_OUTSIDE_CONTRACT);
        UpdateTenantCommand command =
                TenantCommandFixture.update(null, null, null, null, null, null, null, null, null, true, null, null);
        tenantUseCase.updateTenant(userId, tenantId, command);
        assertThat(tenantRepository.findById(tenantId).orElseThrow().getEndDate())
                .isNull();
    }

    private TenantBillingListResponse history(int size) {
        return tenantBillingQueryUseCase.getBillings(userId, tenantId, new PageQuery(0, size), false);
    }

    private void assertError(Runnable operation, ErrorCode code) {
        assertThatThrownBy(operation::run)
                .isInstanceOf(BusinessException.class)
                .extracting("errorCode")
                .isEqualTo(code);
    }
}
