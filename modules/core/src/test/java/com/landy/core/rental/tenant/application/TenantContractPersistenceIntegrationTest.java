package com.landy.core.rental.tenant.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.BDDMockito.willReturn;

import java.time.Clock;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.ZoneId;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.annotation.Transactional;

import com.landy.core.fixture.CoreIntegrationTestApplication;
import com.landy.core.fixture.TenantCommandFixture;
import com.landy.core.rental.domain.vo.Money;
import com.landy.core.rental.payment.infra.persistence.PaymentRepository;
import com.landy.core.rental.property.domain.entity.Property;
import com.landy.core.rental.property.infra.persistence.PropertyRepository;
import com.landy.core.rental.room.domain.entity.Room;
import com.landy.core.rental.room.infra.persistence.RoomRepository;
import com.landy.core.rental.tenant.domain.entity.Tenant;
import com.landy.core.rental.tenant.implementation.TenantUpdater;
import com.landy.core.rental.tenant.infra.persistence.TenantBillingPolicyRepository;
import com.landy.core.rental.tenant.infra.persistence.TenantRepository;
import com.landy.core.user.domain.entity.User;
import com.landy.core.user.domain.type.OAuthProvider;
import com.landy.core.user.domain.type.UserStatus;
import com.landy.core.user.infra.persistence.UserRepository;
import com.landy.usecases.global.application.query.PageQuery;
import com.landy.usecases.global.exception.BusinessException;
import com.landy.usecases.global.exception.ErrorCode;
import com.landy.usecases.rental.application.RentalQueryUseCase;
import com.landy.usecases.rental.payment.application.PaymentUseCase;
import com.landy.usecases.rental.payment.application.dto.SettleOverduePaymentsCommand;
import com.landy.usecases.rental.property.application.PropertyUseCase;
import com.landy.usecases.rental.room.application.RoomMemoUseCase;
import com.landy.usecases.rental.room.application.RoomUseCase;
import com.landy.usecases.rental.room.application.dto.CreateRoomMemoCommand;
import com.landy.usecases.rental.room.application.dto.UpdateRoomCommand;
import com.landy.usecases.rental.tenant.application.TenantUseCase;
import com.landy.usecases.rental.tenant.application.dto.CreateTenantCommand;
import com.landy.usecases.rental.tenant.application.dto.UpdateTenantCommand;
import com.landy.usecases.rental.tenant.application.type.ExternalBillingCycle;
import com.landy.usecases.rental.tenant.application.type.ExternalBillingTiming;
import com.landy.usecases.rental.tenant.application.type.ExternalContractType;

/** HTTP와 분리하여 계약·호실·청구 정책·납부의 실제 저장과 금액 경계를 검증한다. */
@SpringBootTest(
        classes = CoreIntegrationTestApplication.class,
        webEnvironment = SpringBootTest.WebEnvironment.NONE,
        properties = "spring.config.import=classpath:landy-runtime.yml,classpath:landy-test.yml")
@ActiveProfiles({"test", "core-integration-test"})
@Transactional
class TenantContractPersistenceIntegrationTest {

    @Autowired
    private UserRepository users;

    @Autowired
    private PropertyRepository properties;

    @Autowired
    private RoomRepository rooms;

    @Autowired
    private TenantRepository tenants;

    @Autowired
    private TenantBillingPolicyRepository policies;

    @Autowired
    private PaymentRepository payments;

    @Autowired
    private TenantUseCase tenantUseCase;

    @Autowired
    private RoomUseCase roomUseCase;

    @Autowired
    private RoomMemoUseCase roomMemoUseCase;

    @Autowired
    private PropertyUseCase propertyUseCase;

    @Autowired
    private PaymentUseCase paymentUseCase;

    @Autowired
    private RentalQueryUseCase rentalQueryUseCase;

    @Autowired
    private TenantUpdater tenantUpdater;

    @MockitoBean
    private Clock clock;

    private Long userId;
    private Long propertyId;

    @BeforeEach
    void setUp() {
        today("2026-07-10");
        User user = users.save(User.builder()
                .email(UUID.randomUUID() + "@example.com")
                .provider(OAuthProvider.GOOGLE)
                .userStatus(UserStatus.VERIFIED)
                .build());
        userId = user.getUserId();
        Property property = properties.save(Property.create(userId, "계약 검증 건물", null));
        propertyId = property.getPropertyId();
    }

    @Test
    void unlimitedParkingContractsKeepIndependentRoomsAndOptionalVehicles() {
        Tenant first = create(ExternalContractType.PARKING, null, null, propertyId);
        Tenant second = create(ExternalContractType.PARKING, null, "12가3456", propertyId);
        assertThat(first.getRoomId()).isNotNull().isNotEqualTo(second.getRoomId());
        assertThat(rooms.findById(first.getRoomId()).orElseThrow().getName()).isNull();
        assertThat(first.getParkingEnabled()).isTrue();
        assertThat(first.getVehicleNumber()).isNull();
        assertThat(policies.findAllByTenantIdInAndDeletedAtIsNull(List.of(first.getTenantId(), second.getTenantId())))
                .hasSize(2);
        assertThat(tenantUseCase.getTenant(userId, first.getTenantId()).roomNumber())
                .isEqualTo("주차");
        assertThat(tenantUseCase.getTenants(userId, propertyId).items())
                .hasSize(2)
                .allSatisfy(item -> assertThat(item.roomNumber()).isEqualTo("주차"));
        assertThat(roomUseCase.getRoom(userId, first.getRoomId()).parkingRoom()).isTrue();
        assertThat(propertyUseCase
                        .getPropertySummary(userId, propertyId, YearMonth.of(2026, 7))
                        .totalAmount())
                .isEqualTo(200000L);
    }

    @ParameterizedTest
    @ValueSource(strings = {"ROOM", "COMMERCIAL", "OTHERS"})
    void deletedContractDoesNotBlockRecreationWithTheSameRoomAndPeriod(String type) {
        ExternalContractType contractType = ExternalContractType.valueOf(type);
        Tenant original = create(contractType, "101", null, propertyId);
        tenantUseCase.deleteTenant(userId, original.getTenantId());
        tenants.flush();

        Tenant recreated = create(contractType, "101", null, propertyId);

        assertThat(original.getDeletedAt()).isNotNull();
        assertThat(recreated.getTenantId()).isNotEqualTo(original.getTenantId());
        assertThat(recreated.getRoomId()).isEqualTo(original.getRoomId());
        assertThat(recreated.getStartDate()).isEqualTo(original.getStartDate());
        assertThat(recreated.getEndDate()).isNull();
        assertThat(tenants.findOverlappingTenantIds(
                        original.getRoomId(), original.getStartDate(), LocalDate.of(9999, 12, 31)))
                .containsExactly(recreated.getTenantId());
    }

    @Test
    void deletingOneOfOverlappingContractsKeepsTheOtherAndExplicitApprovalStillAllowsCreation() {
        Tenant original = create(ExternalContractType.ROOM, "101", null, propertyId);
        Tenant overlap = create(ExternalContractType.ROOM, "101", null, propertyId, true);
        tenantUseCase.deleteTenant(userId, overlap.getTenantId());
        tenants.flush();

        assertBusinessError(
                () -> create(ExternalContractType.ROOM, "101", null, propertyId),
                ErrorCode.TENANT_ROOM_NUMBER_DUPLICATED);
        Tenant approved = create(ExternalContractType.ROOM, "101", null, propertyId, true);

        assertThat(original.getDeletedAt()).isNull();
        assertThat(approved.getRoomId()).isEqualTo(original.getRoomId());
        assertThat(tenants.findOverlappingTenantIds(
                        original.getRoomId(), original.getStartDate(), LocalDate.of(9999, 12, 31)))
                .containsExactlyInAnyOrder(original.getTenantId(), approved.getTenantId());
    }

    @Test
    void oldParkingPatchKeepsRoomIdentityAndVehicleUntilExplicitClearing() {
        Tenant tenant = create(ExternalContractType.PARKING, null, "12가3456", propertyId);
        Long roomId = tenant.getRoomId();
        tenantUseCase.updateTenant(userId, tenant.getTenantId(), patch("수정", "주차", propertyId, null, null, null));
        assertThat(tenant.getRoomId()).isEqualTo(roomId);
        assertThat(tenant.getVehicleNumber()).isEqualTo("12가3456");
        tenantUseCase.updateTenant(userId, tenant.getTenantId(), patch(null, null, null, null, null, true));
        assertThat(tenant.getParkingEnabled()).isTrue();
        assertThat(tenant.getVehicleNumber()).isNull();
        assertBusinessError(
                () -> tenantUseCase.updateTenant(
                        userId, tenant.getTenantId(), patch(null, null, null, false, null, null)),
                ErrorCode.TENANT_PARKING_INVALID);
    }

    @Test
    void roomParkingCheckboxNeverCreatesAnAdditionalContractOrRoom() {
        Tenant tenant = create(ExternalContractType.ROOM, "101", null, propertyId);
        Long roomId = tenant.getRoomId();
        tenantUseCase.updateTenant(userId, tenant.getTenantId(), patch(null, null, null, true, null, null));
        tenantUseCase.updateTenant(userId, tenant.getTenantId(), patch(null, null, null, null, "12가3456", null));
        tenantUseCase.updateTenant(userId, tenant.getTenantId(), patch("수정", null, null, null, null, null));
        assertThat(tenant.getVehicleNumber()).isEqualTo("12가3456");
        tenantUseCase.updateTenant(userId, tenant.getTenantId(), patch(null, null, null, false, null, null));
        assertThat(tenant.getVehicleNumber()).isNull();
        assertThat(tenant.getRoomId()).isEqualTo(roomId);
        assertThat(tenants.findAllByUserIdAndDeletedAtIsNullOrderByCreatedAtDesc(userId))
                .hasSize(1);
        assertThat(rooms.findAllByUserIdAndPropertyIdAndDeletedAtIsNullOrderByNameAsc(userId, propertyId))
                .hasSize(1);
    }

    @ParameterizedTest
    @ValueSource(strings = {"COMMERCIAL", "OTHERS"})
    void namedSpacesKeepContractPeriodExclusion(String type) {
        ExternalContractType contractType = ExternalContractType.valueOf(type);
        String name = type.equals("COMMERCIAL") ? "1층 상가" : "창고 A";
        Tenant tenant = create(contractType, name, null, propertyId);
        assertThat(tenantUseCase.getTenant(userId, tenant.getTenantId()).roomNumber())
                .isEqualTo(name);
        assertBusinessError(
                () -> create(contractType, name, null, propertyId), ErrorCode.TENANT_ROOM_NUMBER_DUPLICATED);
    }

    @Test
    void contractTypeAndParkingRoomIdentityCannotBeReassigned() {
        Tenant tenant = create(ExternalContractType.PARKING, null, "12가3456", propertyId);
        UpdateTenantCommand changeType = new UpdateTenantCommand(
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                false,
                null,
                null,
                ExternalContractType.ROOM,
                null,
                null,
                null);
        assertBusinessError(
                () -> tenantUseCase.updateTenant(userId, tenant.getTenantId(), changeType),
                ErrorCode.TENANT_CONTRACT_TYPE_IMMUTABLE);
        assertBusinessError(
                () -> tenantUseCase.updateTenant(
                        userId, tenant.getTenantId(), patch(null, "101", null, null, null, null)),
                ErrorCode.TENANT_PARKING_INVALID);
        assertBusinessError(
                () -> roomUseCase.updateRoom(userId, tenant.getRoomId(), new UpdateRoomCommand("101")),
                ErrorCode.TENANT_PARKING_INVALID);
    }

    @Test
    void movingParkingKeepsMemoAndDeletionGuardsWhileRetainingBillingHistory() {
        Long secondPropertyId =
                properties.save(Property.create(userId, "두 번째 건물", null)).getPropertyId();
        Tenant tenant = create(ExternalContractType.PARKING, null, null, secondPropertyId);
        Long roomId = tenant.getRoomId();
        roomMemoUseCase.createMemo(userId, roomId, new CreateRoomMemoCommand("리모컨 전달 완료", null));
        tenantUseCase.updateTenant(userId, tenant.getTenantId(), patch(null, null, propertyId, null, null, null));
        assertThat(tenant.getRoomId()).isEqualTo(roomId);
        assertThat(rooms.findById(roomId).orElseThrow().getPropertyId()).isEqualTo(propertyId);
        assertThat(roomMemoUseCase
                        .getMemos(userId, roomId, new PageQuery(0, 10))
                        .items())
                .singleElement()
                .satisfies(memo -> assertThat(memo.content()).isEqualTo("리모컨 전달 완료"));
        tenantUseCase.updateTenant(userId, tenant.getTenantId(), patch(null, null, secondPropertyId, null, null, null));
        assertBusinessError(
                () -> propertyUseCase.deleteProperty(userId, secondPropertyId), ErrorCode.PROPERTY_HAS_TENANTS);
        tenantUseCase.deleteTenant(userId, tenant.getTenantId());
        assertThat(rooms.findByRoomIdAndDeletedAtIsNull(roomId)).isEmpty();
        assertThat(policies.findAllByTenantIdInAndDeletedAtIsNull(List.of(tenant.getTenantId())))
                .isNotEmpty();
        propertyUseCase.deleteProperty(userId, secondPropertyId);
        assertThat(properties.findById(secondPropertyId).orElseThrow().isDeleted())
                .isTrue();
    }

    @Test
    void foreignPropertyCannotCreateAParkingRoomOrContract() {
        Long foreignProperty =
                properties.save(Property.create(userId + 1000L, "타인 건물", null)).getPropertyId();
        assertBusinessError(
                () -> create(ExternalContractType.PARKING, null, null, foreignProperty), ErrorCode.PROPERTY_FORBIDDEN);
        assertThat(tenants.findAllByUserIdAndDeletedAtIsNullOrderByCreatedAtDesc(userId))
                .isEmpty();
        assertThat(rooms.findAllByUserIdAndPropertyIdAndDeletedAtIsNullOrderByNameAsc(userId, foreignProperty))
                .isEmpty();
    }

    @Test
    void onePropertyAcceptsEveryContractTypeAndAggregatesAllCharges() {
        create(ExternalContractType.ROOM, "101", null, propertyId);
        create(ExternalContractType.COMMERCIAL, "1층 상가", null, propertyId);
        create(ExternalContractType.OTHERS, "창고 A", null, propertyId);
        create(ExternalContractType.PARKING, null, null, propertyId);
        assertThat(tenantUseCase.getTenants(userId, propertyId).items())
                .hasSize(4)
                .extracting(item -> item.contractType())
                .containsExactlyInAnyOrder(ExternalContractType.values());
        assertThat(propertyUseCase
                        .getPropertySummary(userId, propertyId, YearMonth.of(2026, 7))
                        .totalAmount())
                .isEqualTo(400000L);
    }

    @ParameterizedTest
    @CsvSource({"2026-08-01, MONTHLY", "2026-10-01, MONTHLY", "2026-08-01, ONE_TIME", "2026-10-01, ONE_TIME"})
    void unpayableTotalsDoNotCreatePastOrFutureContractRows(String start, String cycle) {
        today("2026-09-15");
        saveVacantRoomIfAbsent("101", propertyId);
        long beforeTenants = tenants.count();
        long beforeRooms = rooms.count();
        CreateTenantCommand command = billingCommand(start, cycle, Money.MAX_WON, 1L);
        assertBusinessError(() -> tenantUseCase.createTenant(userId, command), ErrorCode.TENANT_BILLING_AMOUNT_INVALID);
        assertThat(tenants.count()).isEqualTo(beforeTenants);
        assertThat(rooms.count()).isEqualTo(beforeRooms);
    }

    @ParameterizedTest
    @ValueSource(strings = {"MONTHLY", "ONE_TIME"})
    void acceptedTotalExactlyAtLimitCreatesInitialPayment(String cycle) {
        today("2026-09-15");
        saveVacantRoomIfAbsent("101", propertyId);
        Long tenantId = tenantUseCase.createTenant(userId, billingCommand("2026-08-01", cycle, Money.MAX_WON - 1, 1L));
        assertThat(payments.findAllByUserIdAndTenantIdAndBillingMonthAndDeletedAtIsNull(
                        userId, tenantId, LocalDate.of(2026, 8, 1)))
                .singleElement()
                .satisfies(payment -> assertThat(payment.getAmount()).isEqualTo(Money.MAX_WON));
    }

    @Test
    void acceptedFutureContractSettlesAtLimitAndSummaryRemainsReadable() {
        today("2026-09-15");
        saveVacantRoomIfAbsent("101", propertyId);
        Long tenantId =
                tenantUseCase.createTenant(userId, billingCommand("2026-10-01", "MONTHLY", Money.MAX_WON - 1, 1L));
        today("2026-11-15");
        paymentUseCase.settleOverduePayments(
                userId, new SettleOverduePaymentsCommand(tenantId, LocalDate.of(2026, 11, 15)));
        assertThat(payments.findAllByUserIdAndTenantIdAndBillingMonthAndDeletedAtIsNull(
                        userId, tenantId, LocalDate.of(2026, 10, 1)))
                .singleElement()
                .satisfies(payment -> assertThat(payment.getAmount()).isEqualTo(Money.MAX_WON));
        assertThat(rentalQueryUseCase
                        .getSummary(userId, YearMonth.of(2026, 10), null, 6)
                        .current()
                        .income()
                        .amount())
                .isEqualTo(Money.MAX_WON);
    }

    @Test
    void ownerPartialUpdateValidatesMergedTotal() {
        today("2026-09-15");
        saveVacantRoomIfAbsent("101", propertyId);
        Long tenantId =
                tenantUseCase.createTenant(userId, billingCommand("2026-10-01", "MONTHLY", Money.MAX_WON - 1, 1L));
        UpdateTenantCommand command =
                TenantCommandFixture.update(null, null, null, null, 2L, null, null, null, null, false, null, null);
        assertBusinessError(
                () -> tenantUpdater.update(userId, tenantId, command), ErrorCode.TENANT_BILLING_AMOUNT_INVALID);
        assertThat(tenants.findById(tenantId).orElseThrow().getMaintenanceFee()).isEqualTo(1L);
    }

    private Tenant create(ExternalContractType type, String roomNumber, String vehicle, Long targetProperty) {
        return create(type, roomNumber, vehicle, targetProperty, false);
    }

    private Tenant create(
            ExternalContractType type, String roomNumber, String vehicle, Long targetProperty, boolean allowOverlap) {
        if (type != ExternalContractType.PARKING) {
            saveVacantRoomIfAbsent(roomNumber, targetProperty);
        }
        CreateTenantCommand command = new CreateTenantCommand(
                "이용자",
                roomNumber,
                "010-1234-5678",
                100000L,
                0L,
                0L,
                5,
                ExternalBillingTiming.PREPAID,
                ExternalBillingCycle.MONTHLY,
                LocalDate.of(2026, 7, 1),
                null,
                true,
                targetProperty,
                type,
                null,
                vehicle,
                null,
                allowOverlap);
        Long tenantId = tenantUseCase.createTenant(userId, command);
        return tenants.findById(tenantId).orElseThrow();
    }

    /** 원본 상태 검증은 이름 있는 공실을 먼저 만들고 계약을 그 공실에 연결하는 흐름을 사용한다. */
    private void saveVacantRoomIfAbsent(String name, Long targetProperty) {
        if (!rooms.existsByPropertyIdAndNameAndDeletedAtIsNull(targetProperty, name)) {
            Room room = Room.builder()
                    .userId(userId)
                    .propertyId(targetProperty)
                    .name(name)
                    .build();
            rooms.saveAndFlush(room);
        }
    }

    private CreateTenantCommand billingCommand(String start, String cycle, long rent, long maintenance) {
        return TenantCommandFixture.create(
                "금액 검증 계약",
                "101",
                "010-1234-5678",
                rent,
                maintenance,
                0L,
                5,
                ExternalBillingTiming.PREPAID,
                ExternalBillingCycle.valueOf(cycle),
                LocalDate.parse(start),
                "ONE_TIME".equals(cycle) ? LocalDate.parse(start).plusYears(1).minusDays(1) : null,
                true,
                propertyId);
    }

    private UpdateTenantCommand patch(
            String name, String roomNumber, Long property, Boolean parking, String vehicle, Boolean clearVehicle) {
        return new UpdateTenantCommand(
                name,
                roomNumber,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                false,
                null,
                property,
                null,
                parking,
                vehicle,
                clearVehicle);
    }

    private void today(String date) {
        ZoneId zone = ZoneId.of("Asia/Seoul");
        willReturn(zone).given(clock).getZone();
        willReturn(LocalDate.parse(date).atTime(12, 0).atZone(zone).toInstant())
                .given(clock)
                .instant();
    }

    private void assertBusinessError(
            org.assertj.core.api.ThrowableAssert.ThrowingCallable action, ErrorCode errorCode) {
        assertThatThrownBy(action)
                .isInstanceOfSatisfying(
                        BusinessException.class,
                        exception -> assertThat(exception.getErrorCode()).isEqualTo(errorCode));
    }
}
