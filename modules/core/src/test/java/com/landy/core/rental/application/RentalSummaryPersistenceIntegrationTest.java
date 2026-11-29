package com.landy.core.rental.application;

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

import jakarta.persistence.EntityManager;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.annotation.Transactional;

import com.landy.core.fixture.CoreIntegrationTestApplication;
import com.landy.core.fixture.PaymentFixture;
import com.landy.core.fixture.TenantFixture;
import com.landy.core.rental.expense.domain.entity.Expense;
import com.landy.core.rental.expense.domain.type.ExpenseCategory;
import com.landy.core.rental.expense.infra.persistence.ExpenseRepository;
import com.landy.core.rental.payment.domain.entity.Payment;
import com.landy.core.rental.payment.domain.type.PaymentSource;
import com.landy.core.rental.payment.infra.persistence.PaymentRepository;
import com.landy.core.rental.property.domain.entity.Property;
import com.landy.core.rental.property.infra.persistence.PropertyRepository;
import com.landy.core.rental.room.domain.entity.Room;
import com.landy.core.rental.room.infra.persistence.RoomRepository;
import com.landy.core.rental.tenant.domain.entity.Tenant;
import com.landy.core.rental.tenant.domain.entity.TenantBillingPolicy;
import com.landy.core.rental.tenant.domain.type.BillingCycle;
import com.landy.core.rental.tenant.domain.type.BillingTiming;
import com.landy.core.rental.tenant.domain.type.ContractType;
import com.landy.core.rental.tenant.implementation.TenantBillingPolicyManager;
import com.landy.core.rental.tenant.infra.persistence.TenantBillingPolicyRepository;
import com.landy.core.rental.tenant.infra.persistence.TenantRepository;
import com.landy.core.user.domain.entity.User;
import com.landy.core.user.domain.type.OAuthProvider;
import com.landy.core.user.domain.type.UserStatus;
import com.landy.core.user.infra.persistence.UserRepository;
import com.landy.usecases.global.exception.BusinessException;
import com.landy.usecases.global.exception.ErrorCode;
import com.landy.usecases.rental.application.RentalQueryUseCase;
import com.landy.usecases.rental.application.dto.RentalSummaryResponse;
import com.landy.usecases.rental.application.dto.RentalSummaryResponse.Change;
import com.landy.usecases.rental.payment.application.PaymentUseCase;
import com.landy.usecases.rental.payment.application.dto.UpdatePaymentCommand;
import com.landy.usecases.rental.tenant.application.TenantUseCase;

/** 실제 납부·정책·지출 저장소로 임대 수익 계산과 삭제 이후의 이력 보존을 검증한다. */
@org.springframework.test.context.ActiveProfiles({"test", "core-integration-test"})
@SpringBootTest(
        classes = CoreIntegrationTestApplication.class,
        webEnvironment = SpringBootTest.WebEnvironment.NONE,
        properties = "spring.config.import=classpath:landy-runtime.yml,classpath:landy-test.yml")
@Transactional
class RentalSummaryPersistenceIntegrationTest {

    private static final ZoneId SEOUL = ZoneId.of("Asia/Seoul");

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
    private ExpenseRepository expenseRepository;

    @Autowired
    private TenantBillingPolicyRepository policyRepository;

    @Autowired
    private TenantBillingPolicyManager tenantBillingPolicyManager;

    @Autowired
    private RentalQueryUseCase rentalQueryUseCase;

    @Autowired
    private EntityManager entityManager;

    @Autowired
    private PaymentUseCase paymentUseCase;

    @Autowired
    private TenantUseCase tenantUseCase;

    @MockitoBean
    private Clock clock;

    private Long userId;
    private Long propertyId;
    private Long roomId;

    @BeforeEach
    void setUp() {
        willReturn(Instant.parse("2026-09-11T15:30:00Z")).given(clock).instant();
        willReturn(SEOUL).given(clock).getZone();
        userId = createUser().getUserId();
        propertyId = propertyRepository
                .save(Property.builder().userId(userId).name("공덕빌라").build())
                .getPropertyId();
        roomId = roomRepository
                .save(Room.builder()
                        .userId(userId)
                        .propertyId(propertyId)
                        .name("302")
                        .build())
                .getRoomId();
    }

    @Test
    void supportsFilteringByBuildingWithoutLeakingOtherOwners() throws Exception {
        expense(propertyId, 200, "2026-09-12");
        Tenant tenant = tenant(500000, 0, LocalDate.of(2026, 1, 1), BillingCycle.MONTHLY, BillingTiming.PREPAID);
        payment(tenant, "2026-09", 500000, "2026-09-05");
        Long otherProperty = propertyRepository
                .save(Property.builder().userId(userId).name("성산빌라").build())
                .getPropertyId();
        expense(otherProperty, 300, "2026-09-12");
        Long stranger = createUser().getUserId();
        Long foreignProperty = propertyRepository
                .save(Property.builder().userId(stranger).name("타인 건물").build())
                .getPropertyId();
        expenseRepository.save(Expense.builder()
                .userId(stranger)
                .propertyId(foreignProperty)
                .amount(700000L)
                .spentAt(LocalDate.of(2026, 9, 10))
                .category(ExpenseCategory.OTHER)
                .build());

        RentalSummaryResponse summary1 = summary("2026-09");
        assertThat(summary1.current().income().amount()).isEqualTo(500000);
        assertThat(summary1.current().expense().amount()).isEqualTo(500);
        assertThat(summary1.current().netAmount()).isEqualTo(499500);
        RentalSummaryResponse summary2 = summary("2026-09", otherProperty);
        assertThat(summary2.propertyId()).isEqualTo(otherProperty);
        assertThat(summary2.current().income().amount()).isEqualTo(0);
        assertThat(summary2.current().expense().amount()).isEqualTo(300);
        assertThatThrownBy(() -> summary("2026-09", foreignProperty))
                .isInstanceOf(BusinessException.class)
                .extracting("errorCode")
                .isEqualTo(ErrorCode.PROPERTY_FORBIDDEN);
    }

    @Test
    void lateCompletionStaysInItsBillingMonthAndDoesNotRewriteThePriorCutoff() throws Exception {
        Tenant tenant = tenant(500000, 0, LocalDate.of(2026, 8, 1), BillingCycle.MONTHLY, BillingTiming.PREPAID);
        Payment august = payment(tenant, "2026-08", 300000, "2026-08-28");
        // 부분 납부는 낸 만큼 수입에 반영하고 회차는 미납으로 남는다.
        RentalSummaryResponse summary3 = summary("2026-08");
        assertThat(summary3.current().income().amount()).isEqualTo(300000);
        assertThat(summary3.current().income().paidCount()).isEqualTo(0);
        assertThat(summary3.current().income().unpaidCount()).isEqualTo(1);
        assertThat(summary3.current().income().scheduledAmount()).isEqualTo(0);
        assertThat(summary3.current().income().unpaidAmount()).isEqualTo(0);
        assertThat(summary3.current().income().overdueAmount()).isEqualTo(200000);
        paymentUseCase.updatePayment(
                userId,
                august.getPaymentId(),
                new UpdatePaymentCommand(null, LocalDate.of(2026, 9, 5), 500000L, null, null, null));
        RentalSummaryResponse summary4 = summary("2026-08");
        assertThat(summary4.current().income().amount()).isEqualTo(500000);
        assertThat(summary4.current().income().paidCount()).isEqualTo(1);
        assertThat(summary4.current().income().scheduledAmount()).isEqualTo(0);
        assertThat(summary4.current().income().unpaidAmount()).isEqualTo(0);
        assertThat(summary4.current().income().overdueAmount()).isEqualTo(0);
        assertThat(summary4.comparison().type()).isEqualTo(RentalSummaryResponse.ComparisonType.PREVIOUS_MONTH);
        assertThat(summary4.current().paymentAsOfDate()).isEqualTo(LocalDate.parse("2026-09-12"));
        RentalSummaryResponse summary5 = summary("2026-09");
        assertThat(summary5.current().income().amount()).isEqualTo(0);
        assertThat(summary5.current().income().unpaidAmount()).isEqualTo(500000);
        assertThat(summary5.current().income().overdueAmount()).isEqualTo(0);
        assertThat(summary5.comparison().previous().income().amount()).isEqualTo(0);
        assertThat(summary5.comparison().previous().income().unpaidAmount()).isEqualTo(500000);
        assertThat(summary5.comparison().previous().income().overdueAmount()).isEqualTo(0);
        assertThat(summary5.comparison().previous().paymentAsOfDate()).isEqualTo(LocalDate.parse("2026-08-12"));
        assertThat(summary5.trend().get(4).incomeAmount()).isEqualTo(500000);
    }

    @Test
    void splitsSelectedMonthAmountsWithoutCarryingOverdueBalances() throws Exception {
        Tenant paid = tenant(500000, 0, LocalDate.of(2026, 1, 1), BillingCycle.MONTHLY, BillingTiming.PREPAID);
        Tenant partial = tenant(500000, 0, LocalDate.of(2026, 1, 1), BillingCycle.MONTHLY, BillingTiming.PREPAID);
        tenant(0, 0, LocalDate.of(2026, 1, 1), BillingCycle.MONTHLY, BillingTiming.PREPAID);
        Tenant scheduled = tenantRepository.save(TenantFixture.builder()
                .userId(userId)
                .propertyId(propertyId)
                .roomId(roomId)
                .rentPrice(500000L)
                .maintenanceFee(0L)
                .paymentDay(25)
                .startDate(LocalDate.of(2026, 1, 1))
                .build());
        tenantBillingPolicyManager.createInitialPolicy(scheduled);
        payment(paid, "2026-09", 600000, "2026-08-28");
        payment(partial, "2026-08", 400000, "2026-08-05");
        payment(partial, "2026-09", 200000, "2026-09-01");

        RentalSummaryResponse summary6 = summary("2026-09");
        assertThat(summary6.current().income().amount()).isEqualTo(700000);
        assertThat(summary6.current().income().paidCount()).isEqualTo(1);
        assertThat(summary6.current().income().unpaidCount()).isEqualTo(1);
        assertThat(summary6.current().income().scheduledAmount()).isEqualTo(500000);
        assertThat(summary6.current().income().unpaidAmount()).isEqualTo(300000);
        assertThat(summary6.current().income().overdueAmount()).isEqualTo(0);
        assertThat(summary6.current().to()).isEqualTo(LocalDate.parse("2026-09-12"));
    }

    @Test
    void preservesHistoricalPoliciesAndReconcilesAllChangeAmounts() throws Exception {
        Tenant tenant = tenant(4810000, 0, LocalDate.of(2026, 4, 1), BillingCycle.MONTHLY, BillingTiming.PREPAID);
        policyRepository.save(TenantBillingPolicy.builder()
                .tenantId(tenant.getTenantId())
                .effectiveFromMonth(LocalDate.of(2026, 8, 1))
                .rentPrice(5000000L)
                .maintenanceFee(0L)
                .paymentDay(5)
                .build());
        policyRepository.save(TenantBillingPolicy.builder()
                .tenantId(tenant.getTenantId())
                .effectiveFromMonth(LocalDate.of(2026, 9, 1))
                .rentPrice(4810000L)
                .maintenanceFee(0L)
                .paymentDay(5)
                .build());
        payment(tenant, "2026-08", 5000000, "2026-08-10");
        payment(tenant, "2026-09", 4810000, "2026-09-10");
        ExpenseCategory[] categories = {
            ExpenseCategory.REPAIR_MAINTENANCE,
            ExpenseCategory.UTILITIES,
            ExpenseCategory.OTHER,
            ExpenseCategory.CLEANING
        };
        long[] before = {300000, 400000, 340000, 300000};
        long[] after = {480000, 450000, 380000, 260000};
        for (int i = 0; i < categories.length; i++) {
            expense(propertyId, before[i], "2026-08-10", categories[i]);
            expense(propertyId, after[i], "2026-09-10", categories[i]);
        }
        // 지난달 비교 종료일 이후의 지출은 월 추이에만 포함된다.
        expense(propertyId, 10000, "2026-08-20", ExpenseCategory.OTHER);

        RentalSummaryResponse summary7 = summary("2026-09");
        assertThat(summary7.current().netAmount()).isEqualTo(3240000);
        assertThat(summary7.comparison().previous().netAmount()).isEqualTo(3660000);
        assertThat(summary7.comparison().incomeImpactAmount()).isEqualTo(-190000);
        assertThat(summary7.comparison().expenseImpactAmount()).isEqualTo(-230000);
        assertThat(summary7.comparison().netChangeAmount()).isEqualTo(-420000);
        assertThat(summary7.comparison().changes()).hasSize(5);
        assertThat(summary7.trend().get(4).expenseAmount()).isEqualTo(1350000);
        var response = rentalQueryUseCase.getSummary(userId, YearMonth.of(2026, 9), null, 6);
        assertThat(response.comparison().changes().stream()
                        .mapToLong(Change::impactAmount)
                        .sum())
                .isEqualTo(response.comparison().netChangeAmount());
    }

    @Test
    void usesYearlyAnchorChargesAndPostpaidBillingMonths() throws Exception {
        Tenant yearly = tenant(6000000, 50000, LocalDate.of(2026, 8, 1), BillingCycle.ONE_TIME, BillingTiming.PREPAID);
        payment(yearly, "2026-08", 6050000, "2026-08-01");
        payment(yearly, "2026-09", 50000, "2026-09-01");
        Tenant postpaid = tenant(500000, 0, LocalDate.of(2026, 8, 1), BillingCycle.MONTHLY, BillingTiming.POSTPAID);
        payment(postpaid, "2026-08", 500000, "2026-09-05");

        RentalSummaryResponse summary8 = summary("2026-09");
        assertThat(summary8.current().income().amount()).isEqualTo(50000);
        assertThat(summary8.current().income().paidCount()).isEqualTo(1);
        assertThat(summary8.current().income().unpaidCount()).isEqualTo(0);
        assertThat(summary8.trend().get(4).incomeAmount()).isEqualTo(6550000);
    }

    @Test
    void preservesDeletedResourceHistoryAndExistingInitializedState() throws Exception {
        Tenant tenant = tenant(500000, 0, LocalDate.of(2026, 8, 1), BillingCycle.MONTHLY, BillingTiming.PREPAID);
        paymentRepository.save(PaymentFixture.builder()
                .userId(userId)
                .tenantId(tenant.getTenantId())
                .billingMonth(LocalDate.of(2026, 8, 1))
                .paidAt(LocalDate.of(2026, 8, 5))
                .amount(500000L)
                .paymentSource(PaymentSource.INITIALIZED)
                .build());
        tenant.markDeleted(LocalDateTime.now(clock));
        expenseRepository.save(Expense.builder()
                .userId(userId)
                .propertyId(propertyId)
                .roomId(roomId)
                .amount(100L)
                .spentAt(LocalDate.of(2026, 8, 5))
                .category(ExpenseCategory.OTHER)
                .title("점검")
                .build());
        propertyRepository.findById(propertyId).orElseThrow().markDeleted(LocalDateTime.now(clock));
        roomRepository.findById(roomId).orElseThrow().markDeleted(LocalDateTime.now(clock));

        RentalSummaryResponse summary10 = summary("2026-08", propertyId);
        assertThat(summary10.current().income().amount()).isEqualTo(500000);
        assertThat(summary10.current().netAmount()).isEqualTo(499900);
        RentalSummaryResponse summary11 = summary("2026-09");
        assertThat(summary11.current().income().unpaidCount()).isEqualTo(0);
        assertThat(summary11.current().income().paidCount()).isEqualTo(0);
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void keepsDeletedParkingIncomeWithItsOriginalPolicies(boolean legacyDeletedPolicies) throws Exception {
        Room parkingRoom = roomRepository.save(Room.forParking(userId, propertyId));
        Tenant parking = tenantRepository.save(TenantFixture.builder()
                .userId(userId)
                .propertyId(propertyId)
                .roomId(parkingRoom.getRoomId())
                .contractType(ContractType.PARKING)
                .rentPrice(200000L)
                .maintenanceFee(0L)
                .startDate(LocalDate.of(2026, 8, 1))
                .build());
        policyRepository.save(TenantBillingPolicy.builder()
                .tenantId(parking.getTenantId())
                .effectiveFromMonth(LocalDate.of(2026, 8, 1))
                .rentPrice(100000L)
                .paymentDay(5)
                .build());
        policyRepository.save(TenantBillingPolicy.builder()
                .tenantId(parking.getTenantId())
                .effectiveFromMonth(LocalDate.of(2026, 9, 1))
                .rentPrice(200000L)
                .paymentDay(5)
                .build());
        // 계약 삭제 전 이미 폐기한 정책이 더 최근이더라도 과거 수익을 덮어쓰지 않는다.
        TenantBillingPolicy discarded = TenantBillingPolicy.builder()
                .tenantId(parking.getTenantId())
                .effectiveFromMonth(LocalDate.of(2026, 8, 1))
                .rentPrice(300000L)
                .paymentDay(5)
                .build();
        discarded.markDeleted(LocalDateTime.now(clock).minusDays(1));
        policyRepository.save(discarded);
        payment(parking, "2026-08", 100000, "2026-08-05");
        payment(parking, "2026-09", 200000, "2026-09-05");
        tenantUseCase.deleteTenant(userId, parking.getTenantId());
        var preserved = policyRepository.findAllByTenantIdInAndDeletedAtIsNull(List.of(parking.getTenantId()));
        assertThat(preserved).hasSize(2);
        assertThat(parkingRoom.isDeleted()).isTrue();
        if (legacyDeletedPolicies) {
            // 이전 버전에서 계약과 함께 정책까지 soft delete한 이력도 수익을 유지한다.
            preserved.forEach(policy -> policy.markDeleted(parking.getDeletedAt()));
        }
        entityManager.flush();
        entityManager.clear();
        RentalSummaryResponse summary12 = summary("2026-08");
        assertThat(summary12.current().income().amount()).isEqualTo(100000);
        RentalSummaryResponse summary13 = summary("2026-09");
        assertThat(summary13.current().income().amount()).isEqualTo(200000);
        assertThat(summary13.trend().get(4).incomeAmount()).isEqualTo(100000);
    }

    @Test
    void twentyFourMonthTrendIncludesFirstMonthsLedgerAndExcludesThePrecedingMonth() {
        willReturn(Instant.parse("2026-10-26T15:30:00Z")).given(clock).instant();
        Tenant tenant = tenant(500000, 0, LocalDate.of(2024, 10, 1), BillingCycle.MONTHLY, BillingTiming.PREPAID);
        payment(tenant, "2024-10", 111000, "2024-10-05");
        payment(tenant, "2024-11", 222000, "2024-11-05");
        expense(propertyId, 33300, "2024-10-31");
        expense(propertyId, 4400, "2024-11-01");
        entityManager.flush();
        entityManager.clear();

        RentalSummaryResponse response = rentalQueryUseCase.getSummary(userId, YearMonth.of(2026, 10), null, 24);

        assertThat(response.trend()).hasSize(24);
        assertThat(response.trend().getFirst())
                .isEqualTo(new RentalSummaryResponse.TrendPoint(YearMonth.of(2024, 11), 222000L, 4400L, 217600L));
        assertThat(response.trend().getLast().month()).isEqualTo(YearMonth.of(2026, 10));
        assertThat(response.trend().stream()
                        .mapToLong(RentalSummaryResponse.TrendPoint::incomeAmount)
                        .sum())
                .isEqualTo(222000L);
        assertThat(response.trend().stream()
                        .mapToLong(RentalSummaryResponse.TrendPoint::expenseAmount)
                        .sum())
                .isEqualTo(4400L);
    }

    @Test
    void returnsZerosForAnEmptyAccountAndRejectsInvalidSummaryScope() throws Exception {
        RentalSummaryResponse summary14 = summary("2026-09");
        assertThat(summary14.current().income().amount()).isEqualTo(0);
        assertThat(summary14.current().income().scheduledAmount()).isEqualTo(0);
        assertThat(summary14.current().income().unpaidAmount()).isEqualTo(0);
        assertThat(summary14.current().income().overdueAmount()).isEqualTo(0);
        assertThat(summary14.current().expense().amount()).isEqualTo(0);
        assertThat(summary14.comparison().changes()).hasSize(0);
        assertThat(summary14.trend()).hasSize(6);
        assertThatThrownBy(() -> summary("2026-10"))
                .isInstanceOf(BusinessException.class)
                .extracting("errorCode")
                .isEqualTo(ErrorCode.RENTAL_MONTH_INVALID);
        assertThatThrownBy(() -> summary("2026-09", 999999L))
                .isInstanceOf(BusinessException.class)
                .extracting("errorCode")
                .isEqualTo(ErrorCode.PROPERTY_NOT_FOUND);
    }

    private RentalSummaryResponse summary(String month) {
        return summary(month, null);
    }

    private RentalSummaryResponse summary(String month, Long property) {
        return rentalQueryUseCase.getSummary(userId, YearMonth.parse(month), property, 6);
    }

    private User createUser() {
        return userRepository.save(User.builder()
                .email(UUID.randomUUID() + "@example.com")
                .provider(OAuthProvider.GOOGLE)
                .userStatus(UserStatus.VERIFIED)
                .build());
    }

    private Tenant tenant(long rent, long maintenance, LocalDate start, BillingCycle cycle, BillingTiming timing) {
        Tenant tenant = tenantRepository.save(TenantFixture.builder()
                .userId(userId)
                .propertyId(propertyId)
                .roomId(roomId)
                .rentPrice(rent)
                .maintenanceFee(maintenance)
                .startDate(start)
                .rentBillingCycle(cycle)
                .billingTiming(timing)
                .build());
        tenantBillingPolicyManager.createInitialPolicy(tenant);
        return tenant;
    }

    private Payment payment(Tenant tenant, String month, long amount, String date) {
        return paymentRepository.save(PaymentFixture.builder()
                .userId(userId)
                .tenantId(tenant.getTenantId())
                .billingMonth(YearMonth.parse(month).atDay(1))
                .paidAt(LocalDate.parse(date))
                .amount(amount)
                .build());
    }

    private void expense(Long property, long amount, String date) {
        expense(property, amount, date, ExpenseCategory.OTHER);
    }

    private void expense(Long property, long amount, String date, ExpenseCategory category) {
        expenseRepository.save(Expense.builder()
                .userId(userId)
                .propertyId(property)
                .amount(amount)
                .spentAt(LocalDate.parse(date))
                .category(category)
                .build());
    }
}
