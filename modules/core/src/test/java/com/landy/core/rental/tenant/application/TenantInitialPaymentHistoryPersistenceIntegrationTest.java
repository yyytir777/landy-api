package com.landy.core.rental.tenant.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.BDDMockito.willReturn;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;
import java.util.stream.Stream;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.annotation.Transactional;

import com.landy.core.fixture.TenantCommandFixture;
import com.landy.core.rental.payment.domain.entity.Payment;
import com.landy.core.rental.payment.domain.type.PaymentSource;
import com.landy.core.rental.payment.infra.persistence.PaymentRepository;
import com.landy.core.rental.property.domain.entity.Property;
import com.landy.core.rental.property.infra.persistence.PropertyRepository;
import com.landy.core.rental.room.domain.entity.Room;
import com.landy.core.rental.room.infra.persistence.RoomRepository;
import com.landy.core.rental.tenant.domain.type.BillingCycle;
import com.landy.core.rental.tenant.domain.type.BillingTiming;
import com.landy.core.user.domain.entity.User;
import com.landy.core.user.domain.type.OAuthProvider;
import com.landy.core.user.domain.type.UserStatus;
import com.landy.core.user.infra.persistence.UserRepository;
import com.landy.usecases.rental.tenant.application.TenantBillingQueryUseCase;
import com.landy.usecases.rental.tenant.application.TenantUseCase;
import com.landy.usecases.rental.tenant.application.type.ExternalBillingCycle;
import com.landy.usecases.rental.tenant.application.type.ExternalBillingTiming;

@SpringBootTest(
        classes = com.landy.core.fixture.CoreIntegrationTestApplication.class,
        webEnvironment = SpringBootTest.WebEnvironment.NONE,
        properties = "spring.config.import=classpath:landy-runtime.yml,classpath:landy-test.yml")
@org.springframework.test.context.ActiveProfiles({"test", "core-integration-test"})
@Transactional
class TenantInitialPaymentHistoryPersistenceIntegrationTest {

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private PropertyRepository propertyRepository;

    @Autowired
    private RoomRepository roomRepository;

    @Autowired
    private PaymentRepository paymentRepository;

    @Autowired
    private TenantUseCase tenantUseCase;

    @Autowired
    private TenantBillingQueryUseCase tenantBillingQueryUseCase;

    @MockitoBean
    private Clock clock;

    private Long userId;
    private Long propertyId;

    @BeforeEach
    void setUp() {
        willReturn(Instant.parse("2026-09-16T03:00:00Z")).given(clock).instant();
        willReturn(ZoneId.of("Asia/Seoul")).given(clock).getZone();
        userId = userRepository
                .save(User.builder()
                        .email(UUID.randomUUID() + "@example.com")
                        .provider(OAuthProvider.GOOGLE)
                        .userStatus(UserStatus.VERIFIED)
                        .build())
                .getUserId();
        propertyId = propertyRepository
                .save(Property.builder().userId(userId).name("초기 납부 검증 건물").build())
                .getPropertyId();
        roomRepository.save(
                Room.builder().userId(userId).propertyId(propertyId).name("101").build());
    }

    @ParameterizedTest
    @CsvSource({
        "MONTHLY, PREPAID, 500000, 0, 3",
        "MONTHLY, PREPAID, 0, 50000, 3",
        "MONTHLY, PREPAID, 500000, 50000, 3",
        "MONTHLY, PREPAID, 0, 0, 0",
        "MONTHLY, POSTPAID, 500000, 0, 2",
        "MONTHLY, POSTPAID, 0, 50000, 2",
        "MONTHLY, POSTPAID, 500000, 50000, 2",
        "MONTHLY, POSTPAID, 0, 0, 0",
        "ONE_TIME, PREPAID, 6000000, 0, 1",
        "ONE_TIME, PREPAID, 0, 50000, 3",
        "ONE_TIME, PREPAID, 6000000, 50000, 3",
        "ONE_TIME, PREPAID, 0, 0, 0"
    })
    @DisplayName("등록 시 임대료·관리비 청구가 있는 지난 회차만 초기 납부로 생성한다")
    void initializesOnlyPastInstallmentsWithCharges(
            BillingCycle cycle, BillingTiming timing, long rent, long maintenance, int expectedCount) throws Exception {
        long tenantId = createTenant(cycle, timing, rent, maintenance, 5);

        assertInitialHistory(tenantId, cycle, timing, rent, maintenance, 5, expectedCount);
        assertNoOutstandingPayments(tenantId);
    }

    @ParameterizedTest
    @CsvSource({"PREPAID, 16, 2", "PREPAID, 20, 2", "POSTPAID, 16, 1", "POSTPAID, 20, 1"})
    @DisplayName("관리비만 있는 계약도 등록 당일과 미래 납부 예정일은 초기 납부에서 제외한다")
    void maintenanceOnlyHistoryExcludesTodayAndFutureDueDates(BillingTiming timing, int paymentDay, int expectedCount)
            throws Exception {
        long tenantId = createTenant(BillingCycle.MONTHLY, timing, 0L, 50_000L, paymentDay);

        assertInitialHistory(tenantId, BillingCycle.MONTHLY, timing, 0L, 50_000L, paymentDay, expectedCount);
        assertNoOutstandingPayments(tenantId);
    }

    private long createTenant(BillingCycle cycle, BillingTiming timing, long rent, long maintenance, int paymentDay) {
        com.landy.usecases.rental.tenant.application.dto.CreateTenantCommand command = TenantCommandFixture.create(
                "초기 납부 검증 계약",
                "101",
                "010-1234-5678",
                rent,
                maintenance,
                0L,
                paymentDay,
                ExternalBillingTiming.valueOf(timing.name()),
                ExternalBillingCycle.valueOf(cycle.name()),
                LocalDate.of(2026, 7, 1),
                cycle == BillingCycle.ONE_TIME ? LocalDate.of(2027, 6, 30) : null,
                true,
                propertyId);
        return tenantUseCase.createTenant(userId, command);
    }

    private void assertInitialHistory(
            long tenantId,
            BillingCycle cycle,
            BillingTiming timing,
            long rent,
            long maintenance,
            int paymentDay,
            int expectedCount) {
        List<Payment> payments =
                paymentRepository.findAllByUserIdAndTenantIdInAndDeletedAtIsNull(userId, List.of(tenantId)).stream()
                        .sorted(Comparator.comparing(Payment::getBillingMonth))
                        .toList();
        List<LocalDate> expectedMonths = Stream.iterate(LocalDate.of(2026, 7, 1), month -> month.plusMonths(1))
                .limit(expectedCount)
                .toList();
        assertThat(payments).extracting(Payment::getBillingMonth).containsExactlyElementsOf(expectedMonths);
        assertThat(payments).allSatisfy(payment -> {
            long expectedRent =
                    cycle == BillingCycle.ONE_TIME && payment.getBillingMonth().getMonthValue() != 7 ? 0L : rent;
            LocalDate expectedPaidAt = payment.getBillingMonth()
                    .plusMonths(timing == BillingTiming.POSTPAID ? 1 : 0)
                    .withDayOfMonth(paymentDay);
            assertThat(payment.getAmount()).isEqualTo(expectedRent + maintenance);
            assertThat(payment.getRentAmount()).isEqualTo(expectedRent);
            assertThat(payment.getMaintenanceAmount()).isEqualTo(maintenance);
            assertThat(payment.getPaidAt()).isEqualTo(expectedPaidAt);
            assertThat(payment.getPaymentSource()).isEqualTo(PaymentSource.INITIALIZED);
        });
    }

    private void assertNoOutstandingPayments(long tenantId) {
        com.landy.usecases.rental.tenant.application.dto.TenantCollectionResponse collection =
                tenantBillingQueryUseCase.getTenantCollection(userId, tenantId);
        assertThat(collection.outstandingAmount()).isZero();
        assertThat(collection.outstandingBillings()).isEmpty();
    }
}
