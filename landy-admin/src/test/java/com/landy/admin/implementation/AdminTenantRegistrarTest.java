package com.landy.admin.implementation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.time.LocalDate;
import java.util.Optional;
import java.util.function.UnaryOperator;
import java.util.stream.Stream;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.context.ApplicationEventPublisher;

import com.landy.admin.application.dto.AdminTenantRegistrationCommand;
import com.landy.admin.domain.entity.AdminProperty;
import com.landy.admin.domain.type.AdminBillingTiming;
import com.landy.admin.domain.type.AdminContractType;
import com.landy.admin.domain.type.AdminRentChargeFrequency;
import com.landy.admin.global.exception.AdminErrorCode;
import com.landy.admin.global.exception.AdminException;
import com.landy.admin.infra.persistence.AdminPropertyRepository;
import com.landy.admin.infra.persistence.AdminTenantRepository;

/**
 * 관리자 임차인 등록의 입력 검증과 건물 확인이 사용자 앱 등록과 같은 오류를 같은 순서로 내는지 확인한다. 저장 결과와 사용자 경로의
 * 읽기는 core 데이터 계약 테스트가 실제 PostgreSQL에서 대조한다.
 */
class AdminTenantRegistrarTest {

    private final AdminTenantRepository tenants = mock(AdminTenantRepository.class);
    private final AdminPropertyRepository properties = mock(AdminPropertyRepository.class);
    private final AdminRoomManager rooms = mock(AdminRoomManager.class);
    private final AdminTenantBillingPolicyManager policies = mock(AdminTenantBillingPolicyManager.class);
    private final AdminInitialPaymentHistoryWriter payments = mock(AdminInitialPaymentHistoryWriter.class);
    private final ApplicationEventPublisher events = mock(ApplicationEventPublisher.class);
    private final AdminTenantRegistrar registrar =
            new AdminTenantRegistrar(tenants, properties, rooms, policies, payments, events);

    static Stream<Arguments> rejectedCommands() {
        return Stream.of(
                rejected("blank name", c -> c.name(" "), AdminErrorCode.INVALID_REQUEST),
                rejected("missing room", c -> c.roomNumber(null), AdminErrorCode.INVALID_REQUEST),
                rejected("blank room", c -> c.roomNumber("  "), AdminErrorCode.INVALID_REQUEST),
                rejected("long room", c -> c.roomNumber("1".repeat(256)), AdminErrorCode.INVALID_REQUEST),
                rejected(
                        "parking with room",
                        c -> c.contractType(AdminContractType.PARKING).roomNumber("101"),
                        AdminErrorCode.INVALID_REQUEST),
                rejected(
                        "parking disabled",
                        c -> c.contractType(AdminContractType.PARKING)
                                .roomNumber(null)
                                .parkingEnabled(false),
                        AdminErrorCode.INVALID_REQUEST),
                rejected(
                        "blank vehicle",
                        c -> c.parkingEnabled(true).vehicleNumber(" "),
                        AdminErrorCode.INVALID_REQUEST),
                rejected(
                        "long vehicle",
                        c -> c.parkingEnabled(true).vehicleNumber("1".repeat(33)),
                        AdminErrorCode.INVALID_REQUEST),
                rejected("vehicle without parking", c -> c.vehicleNumber("12가3456"), AdminErrorCode.INVALID_REQUEST),
                rejected("missing phone", c -> c.phone(null), AdminErrorCode.INVALID_REQUEST),
                rejected("phone without dashes", c -> c.phone("01012345678"), AdminErrorCode.INVALID_REQUEST),
                rejected("missing rent", c -> c.rentPrice(null), AdminErrorCode.INVALID_REQUEST),
                rejected("negative rent", c -> c.rentPrice(-1L), AdminErrorCode.INVALID_REQUEST),
                rejected("negative maintenance", c -> c.maintenanceFee(-1L), AdminErrorCode.INVALID_REQUEST),
                rejected("missing deposit", c -> c.depositAmount(null), AdminErrorCode.INVALID_REQUEST),
                rejected("negative deposit", c -> c.depositAmount(-1L), AdminErrorCode.INVALID_REQUEST),
                rejected("missing payment day", c -> c.paymentDay(null), AdminErrorCode.INVALID_REQUEST),
                rejected("payment day zero", c -> c.paymentDay(0), AdminErrorCode.INVALID_REQUEST),
                rejected("payment day 32", c -> c.paymentDay(32), AdminErrorCode.INVALID_REQUEST),
                rejected("missing timing", c -> c.billingTiming(null), AdminErrorCode.INVALID_REQUEST),
                rejected("missing start", c -> c.startDate(null), AdminErrorCode.INVALID_REQUEST),
                rejected(
                        "amount above limit",
                        c -> c.rentPrice(100_000_000_000L).maintenanceFee(1L),
                        AdminErrorCode.TENANT_BILLING_AMOUNT_INVALID),
                rejected(
                        "end before start",
                        c -> c.endDate(LocalDate.of(2025, 12, 31)),
                        AdminErrorCode.TENANT_CONTRACT_DATE_INVALID),
                rejected(
                        "oneTime postpaid",
                        c -> c.rentChargeFrequency(AdminRentChargeFrequency.ONE_TIME)
                                .endDate(LocalDate.of(2027, 12, 31))
                                .billingTiming(AdminBillingTiming.POSTPAID),
                        AdminErrorCode.TENANT_BILLING_CYCLE_TIMING_INVALID));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("rejectedCommands")
    void rejectsInvalidInputBeforeTouchingTheDatabase(
            String scenario, AdminTenantRegistrationCommand command, AdminErrorCode expected) {
        assertThatThrownBy(() -> registrar.create(7L, command))
                .isInstanceOf(AdminException.class)
                .extracting("errorCode")
                .isEqualTo(expected);

        verifyNoInteractions(tenants, properties, rooms, policies, payments, events);
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("propertyFailures")
    void resolvesAndLocksThePropertyBeforeCreatingRooms(
            String scenario, Long requestedPropertyId, Optional<AdminProperty> locked, AdminErrorCode expected) {
        when(properties.findFirstByUserIdAndDeletedAtIsNullOrderByPropertyIdAsc(7L))
                .thenReturn(Optional.empty());
        when(properties.findActiveByPropertyIdForUpdate(any())).thenReturn(locked);

        assertThatThrownBy(() -> registrar.create(
                        7L, new Command().propertyId(requestedPropertyId).build()))
                .isInstanceOf(AdminException.class)
                .extracting("errorCode")
                .isEqualTo(expected);

        verifyNoInteractions(rooms, tenants, policies, payments, events);
    }

    static Stream<Arguments> propertyFailures() {
        return Stream.of(
                Arguments.of("no active property", null, Optional.empty(), AdminErrorCode.PROPERTY_NOT_FOUND),
                Arguments.of("deleted property", 3L, Optional.empty(), AdminErrorCode.PROPERTY_NOT_FOUND),
                Arguments.of("other owner", 3L, Optional.of(property(3L, 8L)), AdminErrorCode.PROPERTY_FORBIDDEN));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("contractTypeDefaults")
    void omittedContractTypeMeansRoom(String scenario, AdminContractType requested) {
        AdminTenantRegistrationCommand command =
                new Command().contractType(requested).build();

        assertThat(command.contractType()).isEqualTo(requested == null ? AdminContractType.ROOM : requested);
    }

    static Stream<Arguments> contractTypeDefaults() {
        return Stream.of(
                Arguments.of("omitted", null),
                Arguments.of("commercial", AdminContractType.COMMERCIAL),
                Arguments.of("others", AdminContractType.OTHERS));
    }

    private static Arguments rejected(String scenario, UnaryOperator<Command> change, AdminErrorCode expected) {
        return Arguments.of(scenario, change.apply(new Command()).build(), expected);
    }

    private static AdminProperty property(Long propertyId, Long userId) {
        AdminProperty property = mock(AdminProperty.class);
        when(property.getPropertyId()).thenReturn(propertyId);
        when(property.getUserId()).thenReturn(userId);
        return property;
    }

    /** 유효한 등록 입력에서 한 값만 바꾸기 위한 빌더다. */
    private static final class Command {

        private String name = "홍길동";
        private String roomNumber = "101";
        private String phone = "010-1234-5678";
        private Long rentPrice = 500_000L;
        private Long maintenanceFee = 50_000L;
        private Long depositAmount = 10_000_000L;
        private Integer paymentDay = 10;
        private AdminBillingTiming billingTiming = AdminBillingTiming.PREPAID;
        private AdminRentChargeFrequency rentChargeFrequency = AdminRentChargeFrequency.MONTHLY;
        private LocalDate startDate = LocalDate.of(2026, 1, 1);
        private LocalDate endDate;
        private Long propertyId = 3L;
        private AdminContractType contractType = AdminContractType.ROOM;
        private Boolean parkingEnabled;
        private String vehicleNumber;

        Command name(String value) {
            name = value;
            return this;
        }

        Command roomNumber(String value) {
            roomNumber = value;
            return this;
        }

        Command phone(String value) {
            phone = value;
            return this;
        }

        Command rentPrice(Long value) {
            rentPrice = value;
            return this;
        }

        Command maintenanceFee(Long value) {
            maintenanceFee = value;
            return this;
        }

        Command depositAmount(Long value) {
            depositAmount = value;
            return this;
        }

        Command paymentDay(Integer value) {
            paymentDay = value;
            return this;
        }

        Command billingTiming(AdminBillingTiming value) {
            billingTiming = value;
            return this;
        }

        Command rentChargeFrequency(AdminRentChargeFrequency value) {
            rentChargeFrequency = value;
            return this;
        }

        Command startDate(LocalDate value) {
            startDate = value;
            return this;
        }

        Command endDate(LocalDate value) {
            endDate = value;
            return this;
        }

        Command propertyId(Long value) {
            propertyId = value;
            return this;
        }

        Command contractType(AdminContractType value) {
            contractType = value;
            return this;
        }

        Command parkingEnabled(Boolean value) {
            parkingEnabled = value;
            return this;
        }

        Command vehicleNumber(String value) {
            vehicleNumber = value;
            return this;
        }

        AdminTenantRegistrationCommand build() {
            return new AdminTenantRegistrationCommand(
                    name,
                    roomNumber,
                    phone,
                    rentPrice,
                    maintenanceFee,
                    depositAmount,
                    paymentDay,
                    billingTiming,
                    rentChargeFrequency,
                    startDate,
                    endDate,
                    true,
                    propertyId,
                    contractType,
                    parkingEnabled,
                    vehicleNumber,
                    null);
        }
    }
}
