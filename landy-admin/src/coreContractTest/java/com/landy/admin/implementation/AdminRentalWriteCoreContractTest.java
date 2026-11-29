package com.landy.admin.implementation;

import static org.assertj.core.api.Assertions.assertThat;

import java.lang.reflect.RecordComponent;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.junit.jupiter.Testcontainers;

import com.landy.admin.AdminCoreContractApplication;
import com.landy.admin.application.AdminPropertyService;
import com.landy.admin.application.AdminTenantService;
import com.landy.admin.application.dto.AdminTenantRegistrationCommand;
import com.landy.admin.application.dto.AdminUpdatePropertyCommand;
import com.landy.admin.application.dto.AdminUpdateTenantCommand;
import com.landy.admin.domain.type.AdminBillingTiming;
import com.landy.admin.domain.type.AdminContractType;
import com.landy.admin.domain.type.AdminRentChargeFrequency;
import com.landy.admin.global.exception.AdminException;
import com.landy.core.fixture.FirebaseTestConfiguration;
import com.landy.core.fixture.SharedPostgres;
import com.landy.usecases.global.application.query.PageQuery;
import com.landy.usecases.global.exception.BusinessException;
import com.landy.usecases.rental.alimtalk.application.TenantAlimtalkUseCase;
import com.landy.usecases.rental.alimtalk.application.dto.TenantDueAlimtalkCommand;
import com.landy.usecases.rental.payment.application.PaymentUseCase;
import com.landy.usecases.rental.property.application.PropertyUseCase;
import com.landy.usecases.rental.property.application.dto.PropertyResponse;
import com.landy.usecases.rental.property.application.dto.UpdatePropertyCommand;
import com.landy.usecases.rental.room.application.RoomUseCase;
import com.landy.usecases.rental.tenant.application.TenantBillingQueryUseCase;
import com.landy.usecases.rental.tenant.application.TenantUseCase;
import com.landy.usecases.rental.tenant.application.dto.CreateTenantCommand;
import com.landy.usecases.rental.tenant.application.dto.UpdateTenantCommand;
import com.landy.usecases.rental.tenant.application.type.ExternalBillingCycle;
import com.landy.usecases.rental.tenant.application.type.ExternalBillingTiming;
import com.landy.usecases.rental.tenant.application.type.ExternalContractType;

/**
 * 관리자 임대 쓰기(계약서 등록, 임차인 수정·삭제, 건물 수정·삭제)가 사용자 경로와 같은 행을 남기고, 관리자가 쓴 계약을 사용자 경로가
 * 같게 읽는지 실제 PostgreSQL 스키마(Flyway)에서 대조한다.
 *
 * <p>같은 입력을 사용자 경로(core 유스케이스)와 관리자 구현에 각각 다른 임대인으로 적용한 뒤 ID·감사 시각을 뺀 행과 사용자 경로의
 * 조회 결과(임차인 상세, 청구 이력, 월 요약, 미수 현황, 납부 이력)를 비교한다. 두 경로 모두 실제 시계의 오늘을 쓰므로 자정에 걸친
 * 실행은 드물게 어긋날 수 있다.
 */
@Testcontainers(disabledWithoutDocker = true)
@SpringBootTest(
        classes = AdminCoreContractApplication.class,
        webEnvironment = SpringBootTest.WebEnvironment.NONE,
        properties = {"spring.flyway.enabled=true", "spring.jpa.hibernate.ddl-auto=validate"})
@Import(FirebaseTestConfiguration.class)
class AdminRentalWriteCoreContractTest {

    static final SharedPostgres.Database POSTGRES = SharedPostgres.newDatabase();

    private static final ZoneId SEOUL = ZoneId.of("Asia/Seoul");
    private static final LocalDate TODAY = LocalDate.now(SEOUL);
    private static final Set<String> GENERATED_KEYS =
            Set.of("tenantId", "propertyId", "roomId", "paymentId", "userId", "calculatedAt", "createdAt", "updatedAt");

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
        registry.add("spring.datasource.driver-class-name", () -> "org.postgresql.Driver");
    }

    @Autowired
    private TenantUseCase tenantUseCase;

    @Autowired
    private TenantBillingQueryUseCase tenantBillingQueryUseCase;

    @Autowired
    private PaymentUseCase paymentUseCase;

    @Autowired
    private PropertyUseCase propertyUseCase;

    @Autowired
    private RoomUseCase roomUseCase;

    @Autowired
    private TenantAlimtalkUseCase tenantAlimtalkUseCase;

    @Autowired
    private AdminTenantRegistrar adminTenantRegistrar;

    @Autowired
    private AdminTenantService adminTenantService;

    @Autowired
    private AdminPropertyService adminPropertyService;

    @Autowired
    private AdminPropertyCoordinateWriter adminPropertyCoordinateWriter;

    @Autowired
    private JdbcClient jdbc;

    static Stream<Registration> registrations() {
        return Stream.of(
                new Registration("경기 유선 계약").phone("031-234-5678"),
                new Registration("부산 유선 계약").phone("051-234-5678"),
                new Registration("서울 8자리 유선 계약").phone("02-2345-6789"),
                new Registration("월세 선불 신규 호실")
                        .start(atDay(YearMonth.from(TODAY).minusMonths(14), 15))
                        .amounts(500_000L, 50_000L)
                        .paymentDay(10),
                new Registration("월세 후불 월말 납부일")
                        .start(atDay(YearMonth.from(TODAY).minusMonths(30), 31))
                        .end(TODAY.plusMonths(6))
                        .timing(AdminBillingTiming.POSTPAID)
                        .paymentDay(31),
                new Registration("기간 일시납 선불 앵커월")
                        .start(atDay(YearMonth.from(TODAY).minusMonths(25), 20))
                        .cycle(AdminRentChargeFrequency.ONE_TIME)
                        .end(TODAY.plusMonths(2))
                        .amounts(6_000_000L, 70_000L)
                        .paymentDay(5),
                new Registration("월주차")
                        .contractType(AdminContractType.PARKING)
                        .room(null)
                        .parking(true, "12가3456")
                        .start(TODAY.minusMonths(3))
                        .amounts(100_000L, 0L)
                        .paymentDay(1),
                new Registration("상가 미래 시작")
                        .contractType(AdminContractType.COMMERCIAL)
                        .start(TODAY.plusMonths(1))
                        .paymentDay(25),
                new Registration("기타 오늘 시작")
                        .contractType(AdminContractType.OTHERS)
                        .start(TODAY)
                        .paymentDay(TODAY.getDayOfMonth()),
                new Registration("120개월 상한")
                        .start(TODAY.minusMonths(150))
                        .amounts(300_000L, 0L)
                        .paymentDay(28),
                new Registration("관리비만")
                        .start(TODAY.minusMonths(5))
                        .amounts(0L, 50_000L)
                        .paymentDay(15),
                new Registration("청구 없음").start(TODAY.minusMonths(5)).amounts(0L, 0L),
                new Registration("호실 계약의 주차 이용")
                        .parking(true, "34나5678")
                        .start(TODAY.minusMonths(2))
                        .paymentDay(29),
                new Registration("알림 설정 지정")
                        .notifications(false, true)
                        .start(TODAY.minusMonths(1))
                        .paymentDay(30),
                new Registration("윤년 2월 29일")
                        .start(LocalDate.of(2024, 2, 29))
                        .end(LocalDate.of(2025, 2, 28))
                        .paymentDay(29),
                new Registration("끝난 계약")
                        .start(TODAY.minusMonths(40))
                        .end(TODAY.minusMonths(10))
                        .amounts(450_000L, 30_000L)
                        .paymentDay(12),
                new Registration("공실이던 기존 호실").room("공실").start(TODAY.minusMonths(4)));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("registrations")
    void registrationWritesTheSameRowsAndIsReadTheSameWayByTheUserPath(Registration registration) {
        Landlord core = landlord();
        Landlord admin = landlord();
        if ("공실".equals(registration.roomNumber)) {
            room(core, "공실");
            room(admin, "공실");
        }

        long coreTenant = tenantUseCase.createTenant(core.userId(), registration.core(core.propertyId()));
        long adminTenant = adminTenantRegistrar.create(admin.userId(), registration.admin(admin.propertyId()));

        assertThat(tenantUseCase.getTenant(core.userId(), coreTenant).phone()).isEqualTo(registration.phone);
        assertThat(tenantUseCase.getTenant(admin.userId(), adminTenant).phone()).isEqualTo(registration.phone);
        assertSameTenantData(core, coreTenant, admin, adminTenant);
        assertSameUserPathReads(core, coreTenant, admin, adminTenant, registration.startDate);
    }

    @Test
    void registrationRejectsTheSameInputsWithTheSameErrors() {
        Landlord core = landlord();
        Landlord admin = landlord();
        Landlord other = landlord();
        Registration first = new Registration("첫 계약").start(TODAY.minusMonths(2));
        tenantUseCase.createTenant(core.userId(), first.core(core.propertyId()));
        adminTenantRegistrar.create(admin.userId(), first.admin(admin.propertyId()));

        List<Registration> rejected = List.of(
                new Registration("같은 호실 기간 중복").start(TODAY.minusMonths(1)),
                new Registration("전화번호 형식").phone("01012345678").room("102"),
                new Registration("금액 상한").amounts(100_000_000_000L, 1L).room("103"),
                new Registration("종료일 역전").start(TODAY).end(TODAY.minusDays(1)).room("104"),
                new Registration("기간 일시납 후불")
                        .cycle(AdminRentChargeFrequency.ONE_TIME)
                        .end(TODAY.plusMonths(2))
                        .timing(AdminBillingTiming.POSTPAID)
                        .room("105"),
                new Registration("주차 계약의 호실 지정")
                        .contractType(AdminContractType.PARKING)
                        .room("106"),
                new Registration("주차 미이용 차량번호").vehicle("12가3456").room("107"));
        for (Registration registration : rejected) {
            assertThat(error(() -> adminTenantRegistrar.create(admin.userId(), registration.admin(admin.propertyId()))))
                    .as(registration.scenario)
                    .isNotNull()
                    .isEqualTo(error(
                            () -> tenantUseCase.createTenant(core.userId(), registration.core(core.propertyId()))));
        }

        Registration valid = new Registration("남의 건물").room("201");
        assertThat(error(() -> adminTenantRegistrar.create(admin.userId(), valid.admin(other.propertyId()))))
                .isEqualTo("PROPERTY_FORBIDDEN")
                .isEqualTo(error(() -> tenantUseCase.createTenant(core.userId(), valid.core(other.propertyId()))));
        assertThat(error(() -> adminTenantRegistrar.create(admin.userId(), valid.admin(Long.MAX_VALUE))))
                .isEqualTo("PROPERTY_NOT_FOUND")
                .isEqualTo(error(() -> tenantUseCase.createTenant(core.userId(), valid.core(Long.MAX_VALUE))));
        // 건물을 생략하면 임대인의 가장 오래된 활성 건물에 등록한다.
        long coreDefault = tenantUseCase.createTenant(core.userId(), valid.core(null));
        long adminDefault = adminTenantRegistrar.create(admin.userId(), valid.admin(null));
        assertThat(tenantRow(coreDefault).get("property_id")).isEqualTo(core.propertyId());
        assertThat(tenantRow(adminDefault).get("property_id")).isEqualTo(admin.propertyId());
        assertSameTenantData(core, coreDefault, admin, adminDefault);
    }

    @Test
    void overlapApprovalRegistersSeparateContractsWithEqualBillingAndUserReads() {
        Landlord core = landlord();
        Landlord admin = landlord();
        Registration first =
                new Registration("원 계약").start(TODAY.minusMonths(12)).end(TODAY).paymentDay(TODAY.getDayOfMonth());
        long firstCore = tenantUseCase.createTenant(core.userId(), first.core(core.propertyId()));
        long firstAdmin = adminTenantRegistrar.create(admin.userId(), first.admin(admin.propertyId()));
        Registration next = new Registration("당일 중복 계약")
                .start(TODAY)
                .end(TODAY.plusYears(1))
                .paymentDay(TODAY.getDayOfMonth());
        assertThat(error(() -> tenantUseCase.createTenant(core.userId(), next.core(core.propertyId()))))
                .isEqualTo("TENANT_ROOM_NUMBER_DUPLICATED");
        assertThat(error(() -> adminTenantRegistrar.create(admin.userId(), next.admin(admin.propertyId()))))
                .isEqualTo("TENANT_ROOM_NUMBER_DUPLICATED");
        next.allowOverlap();
        long nextCore = tenantUseCase.createTenant(core.userId(), next.core(core.propertyId()));
        long nextAdmin = adminTenantRegistrar.create(admin.userId(), next.admin(admin.propertyId()));
        assertSameTenantData(core, firstCore, admin, firstAdmin);
        assertSameTenantData(core, nextCore, admin, nextAdmin);
        assertSameUserPathReads(core, nextCore, admin, nextAdmin, next.startDate);
        assertThat(tenantRow(firstCore).get("end_date")).hasToString(TODAY.toString());
        assertThat(tenantRow(nextCore).get("start_date")).hasToString(TODAY.toString());
        assertThat(tenantUseCase
                        .getRoomAvailability(core.userId(), core.propertyId(), "101", TODAY, TODAY, null)
                        .available())
                .isFalse();
        assertThat(tenantUseCase.getTenants(core.userId(), core.propertyId()).items())
                .hasSize(2);
        var rooms = roomUseCase.getRooms(core.userId(), core.propertyId()).items();
        assertThat(rooms).hasSize(1);
        assertThat(rooms.getFirst().currentTenant().tenantId()).isEqualTo(nextCore);
        assertThat(roomUseCase
                        .getRoomTenants(core.userId(), rooms.getFirst().roomId(), TODAY)
                        .items())
                .hasSize(2);
        var summary = propertyUseCase.getPropertySummary(core.userId(), core.propertyId(), YearMonth.from(TODAY));
        assertThat(summary.tenants())
                .extracting(com.landy.usecases.rental.property.application.dto.PropertyTenantSummary::tenantId)
                .containsExactlyInAnyOrder(firstCore, nextCore);
        assertThat(summary.totalAmount()).isEqualTo(1_000_000L);
        assertThat(normalize(
                        propertyUseCase.getPropertySummary(admin.userId(), admin.propertyId(), YearMonth.from(TODAY))))
                .isEqualTo(normalize(summary));
    }

    static Stream<Update> updates() {
        return Stream.of(
                new Update("지역번호 연락처 변경").phone("031-234-5678"),
                new Update("서울 지역번호 연락처 변경").phone("02-234-5678"),
                new Update("잘못된 지역번호 거절").phone("034-234-5678"),
                new Update("빈 연락처 거절").phone(""),
                new Update("임대료 변경").rent(650_000L),
                new Update("관리비 변경").maintenance(80_000L),
                new Update("납부일 1일").paymentDay(1),
                new Update("납부일 28일").paymentDay(28),
                new Update("납부일 31일과 임대료").paymentDay(31).rent(520_000L),
                new Update("이름·전화·보증금").name("새이름").phone("010-9999-8888").deposit(3_000_000L),
                new Update("새 호실로 이동").room("301"),
                new Update("기존 공실로 이동").room("공실"),
                new Update("계약 연장").end(TODAY.plusYears(2)),
                new Update("시작일 변경과 금액").start(TODAY.minusMonths(7)).rent(510_000L),
                new Update("주차 이용과 차량번호").parking(true, "56다7890"),
                new Update("당월 납부가 있는 상태의 임대료 변경").rent(700_000L).withCurrentMonthPayment(),
                new Update("미래 예약 정책이 있는 상태의 변경").paymentDay(20).withFuturePolicy(),
                new Update("같은 계약 유형").contractType(AdminContractType.ROOM).name("유형유지"),
                new Update("납부일 알림톡만").dueAlimtalk(true),
                new Update("계약 유형 변경 거절").contractType(AdminContractType.COMMERCIAL),
                new Update("기간 역전 거절").end(TODAY.minusYears(3)),
                new Update("금액 상한 거절").rent(100_000_000_000L).maintenance(1L),
                new Update("주차 미이용 차량번호 거절").vehicle("12가3456"),
                new Update("겹치는 호실 거절").room("점유"),
                new Update("겹치는 호실 승인").room("점유").allowOverlap());
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("updates")
    void tenantUpdateWritesTheSameRowsAsTheOwnerUpdate(Update update) {
        Landlord core = landlord();
        Landlord admin = landlord();
        Registration base = new Registration("수정 대상")
                .start(TODAY.minusMonths(6))
                .amounts(500_000L, 50_000L)
                .paymentDay(10);
        long coreTenant = tenantUseCase.createTenant(core.userId(), base.core(core.propertyId()));
        long adminTenant = tenantUseCase.createTenant(admin.userId(), base.core(admin.propertyId()));
        for (Landlord landlord : List.of(core, admin)) {
            room(landlord, "공실");
            long occupied = room(landlord, "점유");
            insertTenant(landlord, occupied, TODAY.minusMonths(1));
        }
        if (update.currentMonthPayment) {
            seedCurrentMonthPayment(core, coreTenant);
            seedCurrentMonthPayment(admin, adminTenant);
        }
        if (update.futurePolicy) {
            seedFuturePolicy(coreTenant);
            seedFuturePolicy(adminTenant);
        }

        String coreError = error(() -> {
            tenantUseCase.updateTenant(core.userId(), coreTenant, update.core());
            if (update.dueAlimtalkEnabled != null) {
                tenantAlimtalkUseCase.updateDueAlimtalk(
                        core.userId(), coreTenant, new TenantDueAlimtalkCommand(update.dueAlimtalkEnabled));
            }
        });
        String adminError =
                error(() -> adminTenantService.updateTenant(adminTenant, update.admin(), update.dueAlimtalkEnabled));

        assertThat(adminError).isEqualTo(coreError);
        if (update.scenario.endsWith("거절")) {
            assertThat(adminError).as("거절 시나리오는 두 경로 모두 실패해야 한다").isNotNull();
        } else {
            assertThat(adminError).as("유효한 수정은 두 경로 모두 성공해야 한다").isNull();
            if (update.phone != null) {
                assertThat(tenantUseCase.getTenant(core.userId(), coreTenant).phone())
                        .isEqualTo(update.phone);
                assertThat(tenantUseCase.getTenant(admin.userId(), adminTenant).phone())
                        .isEqualTo(update.phone);
            }
        }
        assertSameTenantData(core, coreTenant, admin, adminTenant);
        assertThat(roomsOf(admin)).isEqualTo(roomsOf(core));
        assertSameUserPathReads(core, coreTenant, admin, adminTenant, base.startDate);
    }

    @Test
    void parkingTenantDeletionCleansUpTheSameRoomAndRecurringExpenses() {
        Landlord core = landlord();
        Landlord admin = landlord();
        Registration parking = new Registration("월주차 삭제")
                .contractType(AdminContractType.PARKING)
                .room(null)
                .start(TODAY.minusMonths(2))
                .amounts(100_000L, 0L);
        long coreTenant = tenantUseCase.createTenant(core.userId(), parking.core(core.propertyId()));
        long adminTenant = tenantUseCase.createTenant(admin.userId(), parking.core(admin.propertyId()));
        List<Long> coreExpenses =
                seedRecurringExpenses(core, ((Number) tenantRow(coreTenant).get("room_id")).longValue());
        List<Long> adminExpenses =
                seedRecurringExpenses(admin, ((Number) tenantRow(adminTenant).get("room_id")).longValue());

        tenantUseCase.deleteTenant(core.userId(), coreTenant);
        adminTenantService.deleteTenant(adminTenant);

        assertThat(tenantRow(adminTenant).get("deleted_at")).isNotNull();
        assertSameTenantData(core, coreTenant, admin, adminTenant);
        assertThat(roomsOf(admin)).isEqualTo(roomsOf(core));
        assertThat(expenseState(adminExpenses)).isEqualTo(expenseState(coreExpenses));
        assertThat(expenseState(adminExpenses).getFirst()).containsEntry("terminated", TODAY);
        assertThat(error(() -> adminTenantService.deleteTenant(adminTenant)))
                .isEqualTo("TENANT_NOT_FOUND")
                .isEqualTo(error(() -> tenantUseCase.deleteTenant(core.userId(), coreTenant)));
    }

    @Test
    void roomTenantDeletionKeepsTheRoomAndHistory() {
        Landlord core = landlord();
        Landlord admin = landlord();
        Registration room = new Registration("호실 계약 삭제").start(TODAY.minusMonths(5));
        long coreTenant = tenantUseCase.createTenant(core.userId(), room.core(core.propertyId()));
        long adminTenant = tenantUseCase.createTenant(admin.userId(), room.core(admin.propertyId()));

        tenantUseCase.deleteTenant(core.userId(), coreTenant);
        adminTenantService.deleteTenant(adminTenant);

        assertSameTenantData(core, coreTenant, admin, adminTenant);
        assertThat(roomsOf(admin))
                .isEqualTo(roomsOf(core))
                .first()
                .satisfies(row -> assertThat(row.get("deleted")).isEqualTo(false));
    }

    @Test
    void propertyUpdateAndDeletionWriteTheSameRows() {
        Landlord core = landlord();
        Landlord admin = landlord();
        for (Landlord landlord : List.of(core, admin)) {
            property(landlord.userId(), "남는 건물");
        }

        propertyUseCase.updateProperty(core.userId(), core.propertyId(), new UpdatePropertyCommand("바뀐 이름", null));
        adminPropertyService.updateProperty(admin.propertyId(), new AdminUpdatePropertyCommand("바뀐 이름", null));
        assertThat(propertyState(admin.propertyId())).isEqualTo(propertyState(core.propertyId()));

        List<Long> coreExpenses = seedPropertyCascade(core);
        List<Long> adminExpenses = seedPropertyCascade(admin);
        propertyUseCase.deleteProperty(core.userId(), core.propertyId());
        adminPropertyService.deleteProperty(admin.propertyId());

        assertThat(propertyState(admin.propertyId()))
                .isEqualTo(propertyState(core.propertyId()))
                .containsEntry("deleted", true);
        assertThat(roomsOf(admin))
                .isEqualTo(roomsOf(core))
                .allSatisfy(row -> assertThat(row.get("deleted")).isEqualTo(true));
        assertThat(expenseState(adminExpenses)).isEqualTo(expenseState(coreExpenses));
    }

    @Test
    void userPropertyListReadsCoordinatesFilledByAdminWithoutChangingAddressOrName() {
        Landlord admin = landlord();
        String address = "서울 강남구 테헤란로 1";
        jdbc.sql("UPDATE properties SET address = :address WHERE property_id = :id")
                .param("address", address)
                .param("id", admin.propertyId())
                .update();

        assertThat(adminPropertyCoordinateWriter.record(admin.propertyId(), address, 37.5, 127.0))
                .isEqualTo(1);
        assertThat(adminPropertyCoordinateWriter.record(admin.propertyId(), address, 37.6, 127.1))
                .isZero();

        assertThat(propertyUseCase.getProperties(admin.userId()).items())
                .containsExactly(PropertyResponse.of(admin.propertyId(), "건물", address, 37.5, 127.0));
        assertThat(propertyState(admin.propertyId()))
                .containsEntry("name", "건물")
                .containsEntry("address", address)
                .containsEntry("latitude", 37.5)
                .containsEntry("longitude", 127.0)
                .containsEntry("deleted", false);
    }

    @Test
    void userPropertyListReadsAnAddressExplicitlyClearedByAdmin() {
        Landlord admin = landlord();
        jdbc.sql("UPDATE properties SET address = '이전 주소', latitude = 37.5, longitude = 127.0 WHERE property_id = :id")
                .param("id", admin.propertyId())
                .update();

        adminPropertyService.updateProperty(admin.propertyId(), new AdminUpdatePropertyCommand("주소 없는 건물", null, true));

        assertThat(propertyUseCase.getProperties(admin.userId()).items())
                .containsExactly(PropertyResponse.of(admin.propertyId(), "주소 없는 건물", null, null, null));
        assertThat(propertyState(admin.propertyId()))
                .containsEntry("name", "주소 없는 건물")
                .containsEntry("address", null)
                .containsEntry("latitude", null)
                .containsEntry("longitude", null)
                .containsEntry("deleted", false);
    }

    @Test
    void propertyDeletionRejectsTheSameCasesWithTheSameErrors() {
        Landlord core = landlord();
        Landlord admin = landlord();
        assertThat(error(() -> adminPropertyService.deleteProperty(admin.propertyId())))
                .isEqualTo("PROPERTY_LAST_UNDELETABLE")
                .isEqualTo(error(() -> propertyUseCase.deleteProperty(core.userId(), core.propertyId())));

        Registration tenant = new Registration("남은 임차인").start(TODAY.minusMonths(1));
        for (Landlord landlord : List.of(core, admin)) {
            property(landlord.userId(), "남는 건물");
            tenantUseCase.createTenant(landlord.userId(), tenant.core(landlord.propertyId()));
        }
        assertThat(error(() -> adminPropertyService.deleteProperty(admin.propertyId())))
                .isEqualTo("PROPERTY_HAS_TENANTS")
                .isEqualTo(error(() -> propertyUseCase.deleteProperty(core.userId(), core.propertyId())));
        assertThat(propertyState(admin.propertyId())).containsEntry("deleted", false);
    }

    private void assertSameTenantData(Landlord core, long coreTenant, Landlord admin, long adminTenant) {
        assertThat(normalizedRow(tenantRow(adminTenant))).isEqualTo(normalizedRow(tenantRow(coreTenant)));
        assertThat(roomOf(adminTenant)).isEqualTo(roomOf(coreTenant));
        assertThat(policies(adminTenant)).isEqualTo(policies(coreTenant));
        assertThat(payments(adminTenant)).isEqualTo(payments(coreTenant));
        assertThat(roomsOf(admin)).hasSameSizeAs(roomsOf(core));
    }

    /** 관리자가 쓴 계약을 사용자 앱 화면이 쓰는 조회로 읽은 결과가 사용자 경로로 쓴 계약과 같아야 한다. */
    private void assertSameUserPathReads(
            Landlord core, long coreTenant, Landlord admin, long adminTenant, LocalDate startDate) {
        if (tenantRow(coreTenant).get("deleted_at") != null) {
            return;
        }
        assertThat(normalize(tenantUseCase.getTenant(admin.userId(), adminTenant)))
                .isEqualTo(normalize(tenantUseCase.getTenant(core.userId(), coreTenant)));
        PageQuery allRows = new PageQuery(0, 200);
        assertThat(normalize(tenantBillingQueryUseCase.getBillings(admin.userId(), adminTenant, allRows, false)))
                .isEqualTo(normalize(tenantBillingQueryUseCase.getBillings(core.userId(), coreTenant, allRows, false)));
        assertThat(normalize(tenantBillingQueryUseCase.getTenantCollection(admin.userId(), adminTenant)))
                .isEqualTo(normalize(tenantBillingQueryUseCase.getTenantCollection(core.userId(), coreTenant)));
        for (YearMonth month : List.of(YearMonth.from(TODAY), YearMonth.from(startDate))) {
            assertThat(read(() -> tenantBillingQueryUseCase.getTenantSummary(admin.userId(), adminTenant, month)))
                    .as("summary %s", month)
                    .isEqualTo(
                            read(() -> tenantBillingQueryUseCase.getTenantSummary(core.userId(), coreTenant, month)));
        }
        assertThat(normalize(paymentUseCase.getPayments(admin.userId(), adminTenant, null, null, allRows)))
                .isEqualTo(normalize(paymentUseCase.getPayments(core.userId(), coreTenant, null, null, allRows)));
    }

    private Map<String, Object> tenantRow(long tenantId) {
        return jdbc.sql("SELECT * FROM tenants WHERE tenant_id = :id")
                .param("id", tenantId)
                .query()
                .singleRow();
    }

    private Map<String, Object> roomOf(long tenantId) {
        Map<String, Object> room = jdbc.sql("""
                        SELECT r.name, r.deleted_at IS NOT NULL AS deleted, r.user_id = t.user_id AS same_owner,
                               r.property_id = t.property_id AS same_property
                        FROM rooms r JOIN tenants t ON t.room_id = r.room_id
                        WHERE t.tenant_id = :id
                        """).param("id", tenantId).query().singleRow();
        return new LinkedHashMap<>(room);
    }

    private List<Map<String, Object>> roomsOf(Landlord landlord) {
        return jdbc.sql("""
                        SELECT name, deleted_at IS NOT NULL AS deleted FROM rooms
                        WHERE property_id = :propertyId ORDER BY room_id
                        """).param("propertyId", landlord.propertyId()).query().listOfRows();
    }

    private List<Map<String, Object>> policies(long tenantId) {
        return jdbc.sql("""
                        SELECT effective_from_month, rent_price, maintenance_fee, payment_day, billing_timing,
                               rent_billing_cycle, deleted_at IS NOT NULL AS deleted
                        FROM tenant_billing_policies WHERE tenant_id = :id
                        ORDER BY effective_from_month, tenant_billing_policy_id
                        """).param("id", tenantId).query().listOfRows();
    }

    private List<Map<String, Object>> payments(long tenantId) {
        return jdbc.sql("""
                        SELECT billing_month, paid_at, amount, rent_amount, maintenance_amount, payment_source,
                               deleted_at IS NOT NULL AS deleted
                        FROM payments WHERE tenant_id = :id ORDER BY billing_month, payment_id
                        """).param("id", tenantId).query().listOfRows();
    }

    private Map<String, Object> propertyState(long propertyId) {
        return jdbc.sql("""
                        SELECT name, address, latitude, longitude, deleted_at IS NOT NULL AS deleted FROM properties
                        WHERE property_id = :id
                        """).param("id", propertyId).query().singleRow();
    }

    private List<Map<String, Object>> expenseState(List<Long> expenseIds) {
        List<Map<String, Object>> states = new ArrayList<>();
        for (Long expenseId : expenseIds) {
            Map<String, Object> row =
                    jdbc.sql("""
                            SELECT recurrence_terminated_on AS terminated, recurrence_effective_to AS effective_to,
                                   deleted_at IS NOT NULL AS deleted
                            FROM expenses WHERE expense_id = :id
                            """).param("id", expenseId).query().singleRow();
            Map<String, Object> state = new LinkedHashMap<>();
            state.put("terminated", localDate(row.get("terminated")));
            state.put("effective_to", localDate(row.get("effective_to")));
            state.put("deleted", row.get("deleted"));
            states.add(state);
        }
        List<Map<String, Object>> exceptions =
                jdbc.sql("""
                        SELECT e.scheduled_date, e.deleted_at IS NOT NULL AS deleted
                        FROM expense_exceptions e WHERE e.recurrence_root_id IN (:ids)
                        ORDER BY e.scheduled_date
                        """).param("ids", expenseIds).query().listOfRows();
        states.addAll(exceptions);
        return states;
    }

    /** 생성 키·소유자 키·감사 시각을 뺀 행이다. 삭제 시각은 있는지만 비교한다. */
    private static Map<String, Object> normalizedRow(Map<String, Object> row) {
        Map<String, Object> normalized = new LinkedHashMap<>(row);
        for (String key : List.of("tenant_id", "user_id", "property_id", "room_id", "created_at", "updated_at")) {
            normalized.remove(key);
        }
        normalized.put("deleted_at", row.get("deleted_at") != null);
        return normalized;
    }

    private Landlord landlord() {
        long userId = jdbc.sql("""
                        INSERT INTO users (provider, email, user_status, notify_due, notify_overdue,
                                           created_at, updated_at)
                        VALUES ('KAKAO', :email, 'VERIFIED', true, true, now(), now())
                        RETURNING user_id
                        """)
                .param("email", UUID.randomUUID() + "@example.com")
                .query(Long.class)
                .single();
        return new Landlord(userId, property(userId, "건물"));
    }

    private long property(long userId, String name) {
        return jdbc.sql("""
                        INSERT INTO properties (user_id, name, created_at, updated_at)
                        VALUES (:userId, :name, now(), now()) RETURNING property_id
                        """)
                .param("userId", userId)
                .param("name", name)
                .query(Long.class)
                .single();
    }

    private long room(Landlord landlord, String name) {
        return jdbc.sql("""
                        INSERT INTO rooms (user_id, property_id, name, created_at, updated_at)
                        VALUES (:userId, :propertyId, :name, now(), now()) RETURNING room_id
                        """)
                .param("userId", landlord.userId())
                .param("propertyId", landlord.propertyId())
                .param("name", name)
                .query(Long.class)
                .single();
    }

    private void insertTenant(Landlord landlord, long roomId, LocalDate startDate) {
        jdbc.sql("""
                        INSERT INTO tenants (user_id, property_id, room_id, name, phone, rent_price, maintenance_fee,
                                             deposit_amount, payment_day, billing_timing, rent_billing_cycle,
                                             start_date, notify_enabled, created_at, updated_at)
                        VALUES (:userId, :propertyId, :roomId, '점유자', '010-1111-2222', 400000, 0, 0, 5, 'PREPAID',
                                'MONTHLY', :startDate, true, now(), now())
                        """)
                .param("userId", landlord.userId())
                .param("propertyId", landlord.propertyId())
                .param("roomId", roomId)
                .param("startDate", startDate)
                .update();
    }

    private void seedCurrentMonthPayment(Landlord landlord, long tenantId) {
        LocalDate month = YearMonth.from(TODAY).atDay(1);
        jdbc.sql("DELETE FROM payments WHERE tenant_id = :tenantId AND billing_month = :month")
                .param("tenantId", tenantId)
                .param("month", month)
                .update();
        jdbc.sql("""
                        INSERT INTO payments (user_id, tenant_id, billing_month, paid_at, amount, rent_amount,
                                              maintenance_amount, payment_source, created_at, updated_at)
                        VALUES (:userId, :tenantId, :month, :month, 550000, 500000, 50000, 'MANUAL', now(), now())
                        """)
                .param("userId", landlord.userId())
                .param("tenantId", tenantId)
                .param("month", month)
                .update();
    }

    private void seedFuturePolicy(long tenantId) {
        jdbc.sql("""
                        INSERT INTO tenant_billing_policies (tenant_id, effective_from_month, rent_price,
                                                             maintenance_fee, payment_day, billing_timing,
                                                             rent_billing_cycle, created_at, updated_at)
                        VALUES (:tenantId, :month, 600000, 50000, 10, 'PREPAID', 'MONTHLY', now(), now())
                        """)
                .param("tenantId", tenantId)
                .param("month", YearMonth.from(TODAY).plusMonths(3).atDay(1))
                .update();
    }

    /** 월주차 전용 호실의 정기 지출(회차 예외 포함)과 같은 건물의 건물 단위 정기 지출이다. */
    private List<Long> seedRecurringExpenses(Landlord landlord, long roomId) {
        long roomExpense = expense(landlord, roomId, null, TODAY.minusMonths(2), null);
        long splitSegment = expense(landlord, roomId, roomExpense, TODAY.plusDays(10), null);
        expenseException(roomExpense, TODAY.plusDays(3));
        expenseException(roomExpense, TODAY.minusDays(3));
        long propertyExpense = expense(landlord, null, null, TODAY.minusMonths(1), null);
        return List.of(roomExpense, splitSegment, propertyExpense);
    }

    /** 건물 삭제가 정리할 공실 호실·호실 정기 지출·건물 정기 지출이다. */
    private List<Long> seedPropertyCascade(Landlord landlord) {
        long vacant = room(landlord, "101");
        long roomExpense = expense(landlord, vacant, null, TODAY.minusMonths(3), null);
        long propertyExpense = expense(landlord, null, null, TODAY.minusMonths(1), TODAY.plusYears(1));
        long laterSegment = expense(landlord, null, propertyExpense, TODAY.plusMonths(2), null);
        expenseException(propertyExpense, TODAY.plusDays(1));
        expenseException(roomExpense, TODAY);
        return List.of(roomExpense, propertyExpense, laterSegment);
    }

    private long expense(Landlord landlord, Long roomId, Long rootId, LocalDate from, LocalDate to) {
        // 분할 규칙의 적용 구간은 최초 규칙과 겹치지 않게 최초 규칙을 먼저 닫는다(PostgreSQL 구간 배타 제약).
        if (rootId != null) {
            jdbc.sql("UPDATE expenses SET recurrence_effective_to = :from WHERE expense_id = :rootId")
                    .param("from", from)
                    .param("rootId", rootId)
                    .update();
        }
        return jdbc.sql("""
                        INSERT INTO expenses (user_id, property_id, room_id, amount, spent_at, category, is_recurring,
                                              recurrence_root_id, recurrence_frequency, recurrence_interval,
                                              recurrence_anchor_date, recurrence_effective_from,
                                              recurrence_effective_to, created_at, updated_at)
                        VALUES (:userId, :propertyId, :roomId, 30000, NULL, 'UTILITIES', true, :rootId, 'MONTHLY', 1,
                                :from, :from, :to, now(), now())
                        RETURNING expense_id
                        """)
                .param("userId", landlord.userId())
                .param("propertyId", landlord.propertyId())
                .param("roomId", roomId)
                .param("rootId", rootId)
                .param("from", from)
                .param("to", to)
                .query(Long.class)
                .single();
    }

    private void expenseException(long rootId, LocalDate scheduledDate) {
        jdbc.sql("""
                        INSERT INTO expense_exceptions (recurrence_root_id, scheduled_date, exception_type,
                                                        created_at, updated_at)
                        VALUES (:rootId, :scheduledDate, 'SKIP', now(), now())
                        """)
                .param("rootId", rootId)
                .param("scheduledDate", scheduledDate)
                .update();
    }

    /** 사용자 경로 조회 결과에서 생성 키와 계산 시각을 빼고 비교할 수 있는 값으로 바꾼다. */
    private static Object normalize(Object value) {
        if (value == null) {
            return null;
        }
        if (value instanceof List<?> list) {
            return list.stream()
                    .map(AdminRentalWriteCoreContractTest::normalize)
                    .toList();
        }
        if (value.getClass().isRecord()) {
            Map<String, Object> components = new LinkedHashMap<>();
            for (RecordComponent component : value.getClass().getRecordComponents()) {
                if (GENERATED_KEYS.contains(component.getName())) {
                    continue;
                }
                try {
                    components.put(
                            component.getName(),
                            normalize(component.getAccessor().invoke(value)));
                } catch (ReflectiveOperationException exception) {
                    throw new IllegalStateException(exception);
                }
            }
            return components;
        }
        return value;
    }

    private static Object read(Supplier<?> query) {
        try {
            return normalize(query.get());
        } catch (BusinessException exception) {
            return exception.getErrorCode().name();
        }
    }

    /** 실패하면 오류 코드 이름, 성공하면 null이다. 사용자 경로와 관리자 오류는 같은 상수 이름을 쓴다. */
    private static String error(Runnable action) {
        try {
            action.run();
            return null;
        } catch (BusinessException exception) {
            return exception.getErrorCode().name();
        } catch (AdminException exception) {
            return exception.getErrorCode().name();
        }
    }

    private static LocalDate localDate(Object value) {
        return value instanceof java.sql.Date date ? date.toLocalDate() : (LocalDate) value;
    }

    private static LocalDate atDay(YearMonth month, int day) {
        return month.atDay(Math.min(day, month.lengthOfMonth()));
    }

    private record Landlord(long userId, long propertyId) {}

    /** 같은 계약 입력을 사용자 경로와 관리자 등록 입력으로 만든다. 생략값은 사용자 앱 등록과 같다. */
    static final class Registration {

        private final String scenario;
        private String name = "홍길동";
        private String roomNumber = "101";
        private String phone = "010-1234-5678";
        private Long rentPrice = 500_000L;
        private Long maintenanceFee = 0L;
        private Long depositAmount = 10_000_000L;
        private Integer paymentDay = 10;
        private AdminBillingTiming billingTiming = AdminBillingTiming.PREPAID;
        private AdminRentChargeFrequency rentChargeFrequency = AdminRentChargeFrequency.MONTHLY;
        private LocalDate startDate = TODAY.minusMonths(3);
        private LocalDate endDate;
        private Boolean notifyEnabled = true;
        private Boolean dueAlimtalkEnabled;
        private AdminContractType contractType = AdminContractType.ROOM;
        private Boolean parkingEnabled;
        private String vehicleNumber;
        private boolean allowContractOverlap;

        Registration(String scenario) {
            this.scenario = scenario;
        }

        Registration allowOverlap() {
            allowContractOverlap = true;
            return this;
        }

        Registration start(LocalDate value) {
            startDate = value;
            return this;
        }

        Registration end(LocalDate value) {
            endDate = value;
            return this;
        }

        Registration amounts(long rent, long maintenance) {
            rentPrice = rent;
            maintenanceFee = maintenance;
            return this;
        }

        Registration paymentDay(int value) {
            paymentDay = value;
            return this;
        }

        Registration timing(AdminBillingTiming value) {
            billingTiming = value;
            return this;
        }

        Registration cycle(AdminRentChargeFrequency value) {
            rentChargeFrequency = value;
            return this;
        }

        Registration contractType(AdminContractType value) {
            contractType = value;
            return this;
        }

        Registration room(String value) {
            roomNumber = value;
            return this;
        }

        Registration phone(String value) {
            phone = value;
            return this;
        }

        Registration parking(Boolean enabled, String vehicle) {
            parkingEnabled = enabled;
            vehicleNumber = vehicle;
            return this;
        }

        Registration vehicle(String vehicle) {
            vehicleNumber = vehicle;
            return this;
        }

        Registration notifications(Boolean notify, Boolean dueAlimtalk) {
            notifyEnabled = notify;
            dueAlimtalkEnabled = dueAlimtalk;
            return this;
        }

        CreateTenantCommand core(Long propertyId) {
            return new CreateTenantCommand(
                    name,
                    roomNumber,
                    phone,
                    rentPrice,
                    maintenanceFee,
                    depositAmount,
                    paymentDay,
                    ExternalBillingTiming.valueOf(billingTiming.name()),
                    ExternalBillingCycle.valueOf(rentChargeFrequency.name()),
                    startDate,
                    endDate,
                    notifyEnabled,
                    propertyId,
                    ExternalContractType.valueOf(contractType.name()),
                    parkingEnabled,
                    vehicleNumber,
                    dueAlimtalkEnabled,
                    allowContractOverlap);
        }

        AdminTenantRegistrationCommand admin(Long propertyId) {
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
                    notifyEnabled,
                    propertyId,
                    contractType,
                    parkingEnabled,
                    vehicleNumber,
                    dueAlimtalkEnabled,
                    allowContractOverlap);
        }

        @Override
        public String toString() {
            return scenario;
        }
    }

    /** 같은 수정 입력을 사용자 경로의 소유자 수정(관리자가 고정하는 값 포함)과 관리자 수정 입력으로 만든다. */
    static final class Update {

        private final String scenario;
        private String name;
        private String roomNumber;
        private String phone;
        private Long rentPrice;
        private Long maintenanceFee;
        private Long depositAmount;
        private Integer paymentDay;
        private LocalDate startDate;
        private LocalDate endDate;
        private AdminContractType contractType;
        private Boolean parkingEnabled;
        private String vehicleNumber;
        private boolean allowContractOverlap;
        private Boolean clearVehicleNumber;
        private Boolean dueAlimtalkEnabled;
        private boolean currentMonthPayment;
        private boolean futurePolicy;

        Update(String scenario) {
            this.scenario = scenario;
        }

        Update allowOverlap() {
            allowContractOverlap = true;
            return this;
        }

        Update name(String value) {
            name = value;
            return this;
        }

        Update room(String value) {
            roomNumber = value;
            return this;
        }

        Update phone(String value) {
            phone = value;
            return this;
        }

        Update rent(long value) {
            rentPrice = value;
            return this;
        }

        Update maintenance(long value) {
            maintenanceFee = value;
            return this;
        }

        Update deposit(long value) {
            depositAmount = value;
            return this;
        }

        Update paymentDay(int value) {
            paymentDay = value;
            return this;
        }

        Update start(LocalDate value) {
            startDate = value;
            return this;
        }

        Update end(LocalDate value) {
            endDate = value;
            return this;
        }

        Update contractType(AdminContractType value) {
            contractType = value;
            return this;
        }

        Update parking(Boolean enabled, String vehicle) {
            parkingEnabled = enabled;
            vehicleNumber = vehicle;
            return this;
        }

        Update vehicle(String vehicle) {
            vehicleNumber = vehicle;
            return this;
        }

        Update dueAlimtalk(boolean value) {
            dueAlimtalkEnabled = value;
            return this;
        }

        Update withCurrentMonthPayment() {
            currentMonthPayment = true;
            return this;
        }

        Update withFuturePolicy() {
            futurePolicy = true;
            return this;
        }

        UpdateTenantCommand core() {
            return new UpdateTenantCommand(
                    name,
                    roomNumber,
                    phone,
                    rentPrice,
                    maintenanceFee,
                    depositAmount,
                    paymentDay,
                    startDate,
                    endDate,
                    false,
                    null,
                    null,
                    contractType == null ? null : ExternalContractType.valueOf(contractType.name()),
                    parkingEnabled,
                    vehicleNumber,
                    clearVehicleNumber,
                    allowContractOverlap);
        }

        AdminUpdateTenantCommand admin() {
            return new AdminUpdateTenantCommand(
                    name,
                    roomNumber,
                    phone,
                    rentPrice,
                    maintenanceFee,
                    depositAmount,
                    paymentDay,
                    startDate,
                    endDate,
                    contractType,
                    parkingEnabled,
                    vehicleNumber,
                    clearVehicleNumber,
                    allowContractOverlap);
        }

        @Override
        public String toString() {
            return scenario;
        }
    }
}
