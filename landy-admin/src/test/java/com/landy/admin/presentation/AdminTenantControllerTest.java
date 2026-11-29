package com.landy.admin.presentation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.YearMonth;
import java.time.ZoneId;
import java.util.Map;

import jakarta.persistence.EntityManager;

import org.hamcrest.Matchers;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.context.WebApplicationContext;

import com.landy.admin.AdminApplication;
import com.landy.admin.fixture.AdminFirebaseTestConfiguration;
import com.landy.admin.fixture.AdminRentalFixture;
import com.landy.admin.fixture.AdminRentalFixture.TenantRow;
import com.landy.admin.fixture.PerRequestPersistenceContextFilter;
import com.landy.admin.global.auth.AdminJwtCodec;

/** 관리자 임차인 조회·수정·삭제 HTTP 계약과 DB에 남는 행을 확인한다. 행은 사용자 경로와 같은 모양으로 SQL로 준비한다. */
@SpringBootTest(classes = AdminApplication.class)
@Import(AdminFirebaseTestConfiguration.class)
@Transactional
class AdminTenantControllerTest {

    private static final ZoneId SEOUL = ZoneId.of("Asia/Seoul");

    @Autowired
    private WebApplicationContext context;

    @Autowired
    private EntityManager entityManager;

    @Autowired
    private JdbcClient jdbcClient;

    @Autowired
    private AdminJwtCodec adminJwtCodec;

    private AdminRentalFixture fixture;
    private MockMvc mockMvc;
    private String adminBearer;
    private Long tenantUserId;
    private Long propertyId;
    private Long roomId;
    private Long tenantId;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.webAppContextSetup(context)
                .addFilters(new PerRequestPersistenceContextFilter(entityManager))
                .build();
        fixture = new AdminRentalFixture(jdbcClient);

        long admin = fixture.admin();
        tenantUserId = admin;
        adminBearer = "Bearer " + adminJwtCodec.issue(admin).accessToken();

        propertyId = fixture.property(admin, "역삼동 원룸", null);
        roomId = fixture.room(admin, propertyId, "101");
        tenantId = fixture.tenant(new TenantRow(admin, propertyId, roomId)
                .deposit(10_000_000L)
                .period(LocalDate.of(2024, 1, 1), LocalDate.of(2025, 1, 1)));
    }

    @ParameterizedTest
    @ValueSource(strings = {"031-234-5678", "051-234-5678", "02-2345-6789"})
    void 지역번호_연락처를_수정하고_같은_값으로_조회한다(String phone) throws Exception {
        patchTenant(tenantId, "{\"phone\":\"" + phone + "\"}").andExpect(status().isOk());
        patchTenant(tenantId, "{\"phone\":null}").andExpect(status().isOk());
        patchTenant(tenantId, "{}").andExpect(status().isOk());
        patchTenant(tenantId, "{\"phone\":\"\"}").andExpect(status().isBadRequest());
        mockMvc.perform(get("/v1/admin/tenants/{id}", tenantId).header(HttpHeaders.AUTHORIZATION, adminBearer))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.phone").value(phone));
    }

    @Test
    void 어드민이_임차인_목록을_조회한다() throws Exception {
        mockMvc.perform(get("/v1/admin/tenants").header(HttpHeaders.AUTHORIZATION, adminBearer))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.tenants").isArray())
                .andExpect(jsonPath("$.tenants.length()").value(Matchers.greaterThanOrEqualTo(1)))
                .andExpect(jsonPath("$.tenants[0].tenantId").value(tenantId))
                .andExpect(jsonPath("$.tenants[0].roomNumber").value("101"))
                .andExpect(jsonPath("$.tenants[0].phone").value("010-1234-5678"))
                .andExpect(jsonPath("$.tenants[0].depositAmount").value(10000000))
                .andExpect(jsonPath("$.tenants[0].startDate").value("2024-01-01"))
                .andExpect(jsonPath("$.tenants[0].endDate").value("2025-01-01"))
                .andExpect(jsonPath("$.tenants[0].billingTiming").value("PREPAID"))
                .andExpect(jsonPath("$.tenants[0].rentChargeFrequency").value("MONTHLY"))
                .andExpect(jsonPath("$.tenants[0].contractType").value("ROOM"))
                .andExpect(jsonPath("$.tenants[0].parkingEnabled").value(false))
                .andExpect(jsonPath("$.tenants[0].vehicleNumber").doesNotExist())
                .andExpect(jsonPath("$.tenants[0].dueAlimtalkEnabled").value(false))
                .andExpect(jsonPath("$.page").value(0))
                .andExpect(jsonPath("$.size").value(20));
    }

    @Test
    void 어드민이_임차인_목록을_계약일로_필터링한다() throws Exception {
        mockMvc.perform(get("/v1/admin/tenants")
                        .param("startDate", "2024-01-01")
                        .param("endDate", "2025-01-01")
                        .header(HttpHeaders.AUTHORIZATION, adminBearer))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.tenants.length()").value(1))
                .andExpect(jsonPath("$.tenants[0].tenantId").value(tenantId));

        mockMvc.perform(get("/v1/admin/tenants")
                        .param("startDate", "2024-02-01")
                        .header(HttpHeaders.AUTHORIZATION, adminBearer))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.tenants.length()").value(0));
    }

    @Test
    void 어드민이_임차인_상세를_조회한다() throws Exception {
        mockMvc.perform(get("/v1/admin/tenants/" + tenantId).header(HttpHeaders.AUTHORIZATION, adminBearer))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.tenantId").value(tenantId))
                .andExpect(jsonPath("$.roomNumber").value("101"))
                .andExpect(jsonPath("$.depositAmount").value(10000000))
                .andExpect(jsonPath("$.startDate").value("2024-01-01"))
                .andExpect(jsonPath("$.endDate").value("2025-01-01"))
                .andExpect(jsonPath("$.phone").value("010-1234-5678"))
                .andExpect(jsonPath("$.createdAt").value("2026-01-01T09:00:00"))
                .andExpect(jsonPath("$.dueAlimtalkEnabled").value(false));
    }

    @Test
    void 월주차_임차인의_호실명은_주차다() throws Exception {
        long parkingRoom = fixture.room(tenantUserId, propertyId, null);
        long parkingTenant = fixture.tenant(new TenantRow(tenantUserId, propertyId, parkingRoom).parking("12가3456"));

        mockMvc.perform(get("/v1/admin/tenants/" + parkingTenant).header(HttpHeaders.AUTHORIZATION, adminBearer))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.roomNumber").value("주차"))
                .andExpect(jsonPath("$.contractType").value("PARKING"))
                .andExpect(jsonPath("$.parkingEnabled").value(true))
                .andExpect(jsonPath("$.vehicleNumber").value("12가3456"));
    }

    @Test
    void 활성_임차인의_호실이_없으면_내부_정합성_오류다() throws Exception {
        jdbcClient
                .sql("UPDATE rooms SET deleted_at = :now WHERE room_id = :roomId")
                .param("now", LocalDateTime.now())
                .param("roomId", roomId)
                .update();

        mockMvc.perform(get("/v1/admin/tenants/" + tenantId).header(HttpHeaders.AUTHORIZATION, adminBearer))
                .andExpect(status().isInternalServerError())
                .andExpect(jsonPath("$.type").value("/problems/internal-error"));
        mockMvc.perform(get("/v1/admin/tenants").header(HttpHeaders.AUTHORIZATION, adminBearer))
                .andExpect(status().isInternalServerError())
                .andExpect(jsonPath("$.type").value("/problems/internal-error"));
    }

    @Test
    void 존재하지_않는_임차인_조회시_404를_반환한다() throws Exception {
        mockMvc.perform(get("/v1/admin/tenants/999999999").header(HttpHeaders.AUTHORIZATION, adminBearer))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.type").value("/problems/tenant-not-found"));
    }

    @Test
    void 어드민이_임차인을_수정한다() throws Exception {
        patchTenant(tenantId, "{\"name\":\"새이름\",\"rentPrice\":600000,\"depositAmount\":20000000}")
                .andExpect(status().isOk());

        Map<String, Object> updated = tenantRow(tenantId);
        assertThat(updated.get("name")).isEqualTo("새이름");
        assertThat(updated.get("rent_price")).isEqualTo(600000L);
        assertThat(updated.get("deposit_amount")).isEqualTo(20000000L);
        assertThat(updated.get("notify_enabled")).isEqualTo(true);
        assertThat(AdminRentalFixture.date(updated.get("end_date"))).isEqualTo(LocalDate.of(2025, 1, 1));
        assertThat(updated.get("updated_at")).isNotEqualTo(updated.get("created_at"));
    }

    @Test
    void 청구_조건이_바뀌면_정책_이력을_남기고_당월_납부가_있으면_다음_달부터_적용한다() throws Exception {
        YearMonth currentMonth = YearMonth.now(SEOUL);
        long longTenant = longRunningTenant();
        fixture.policy(longTenant, LocalDate.of(2024, 1, 1), 500_000L, 0L, 10);
        long futurePolicy =
                fixture.policy(longTenant, currentMonth.plusMonths(3).atDay(1), 550_000L, 0L, 10);
        fixture.payment(
                tenantUserId, longTenant, currentMonth.atDay(1), currentMonth.atDay(1), 500_000L, "MANUAL", null);

        patchTenant(longTenant, "{\"rentPrice\":700000,\"paymentDay\":20}").andExpect(status().isOk());

        Map<String, Object> nextMonthPolicy = jdbcClient
                .sql("""
                        SELECT * FROM tenant_billing_policies
                        WHERE tenant_id = :tenantId AND effective_from_month = :month AND deleted_at IS NULL
                        """)
                .param("tenantId", longTenant)
                .param("month", currentMonth.plusMonths(1).atDay(1))
                .query()
                .singleRow();
        assertThat(nextMonthPolicy.get("rent_price")).isEqualTo(700000L);
        assertThat(nextMonthPolicy.get("maintenance_fee")).isEqualTo(0L);
        assertThat(nextMonthPolicy.get("payment_day")).isEqualTo(20);
        assertThat(nextMonthPolicy.get("billing_timing")).isEqualTo("PREPAID");
        assertThat(nextMonthPolicy.get("rent_billing_cycle")).isEqualTo("MONTHLY");
        // 더 먼 미래에 예약된 정책은 이번 변경으로 덮이므로 soft delete된다.
        assertThat(fixture.row("tenant_billing_policies", "tenant_billing_policy_id", futurePolicy)
                        .get("deleted_at"))
                .isNotNull();
        assertThat(tenantRow(longTenant).get("rent_price")).isEqualTo(700000L);
    }

    @Test
    void 청구_조건이_같으면_정책_이력을_만들지_않는다() throws Exception {
        patchTenant(tenantId, "{\"rentPrice\":500000,\"name\":\"같은금액\"}").andExpect(status().isOk());

        assertThat(fixture.count(
                        "SELECT count(*) FROM tenant_billing_policies WHERE tenant_id = :tenantId",
                        Map.of("tenantId", tenantId)))
                .isZero();
    }

    @Test
    void 금액_합계가_상한을_넘으면_422를_반환한다() throws Exception {
        patchTenant(tenantId, "{\"rentPrice\":100000000000,\"maintenanceFee\":1}")
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.type").value("/problems/tenant-billing-amount-invalid"));
    }

    @Test
    void 어드민이_임차인의_납부일_알림톡_수신_설정을_바꾼다() throws Exception {
        assertThat(tenantRow(tenantId).get("due_alimtalk_enabled")).isEqualTo(false);

        patchTenant(tenantId, "{\"dueAlimtalkEnabled\":true}").andExpect(status().isOk());
        assertThat(tenantRow(tenantId).get("due_alimtalk_enabled")).isEqualTo(true);

        // 다른 필드만 보낸 요청이 수신 설정을 되돌리면 안 된다.
        patchTenant(tenantId, "{\"name\":\"새이름\"}").andExpect(status().isOk());
        assertThat(tenantRow(tenantId).get("due_alimtalk_enabled")).isEqualTo(true);
    }

    @Test
    void 계약종료일이_시작일보다_빠르면_422를_반환한다() throws Exception {
        patchTenant(tenantId, "{\"startDate\":\"2025-01-01\",\"endDate\":\"2024-01-01\"}")
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.type").value("/problems/tenant-contract-date-invalid"));
    }

    @Test
    void 보증금이_음수이면_400을_반환한다() throws Exception {
        patchTenant(tenantId, "{\"depositAmount\":-1}").andExpect(status().isBadRequest());
    }

    @Test
    void 계약_유형은_바꿀_수_없고_같은_유형은_허용한다() throws Exception {
        patchTenant(tenantId, "{\"contractType\":\"COMMERCIAL\"}")
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.type").value("/problems/tenant-contract-type-immutable"));
        patchTenant(tenantId, "{\"contractType\":\"ROOM\",\"name\":\"그대로\"}").andExpect(status().isOk());
        assertThat(tenantRow(tenantId).get("name")).isEqualTo("그대로");
    }

    @Test
    void 주차_이용과_차량번호는_사용자_경로와_같은_규칙으로_바뀐다() throws Exception {
        patchTenant(tenantId, "{\"vehicleNumber\":\"12가3456\"}")
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.type").value("/problems/tenant-parking-invalid"));

        patchTenant(tenantId, "{\"parkingEnabled\":true,\"vehicleNumber\":\"12가3456\"}")
                .andExpect(status().isOk());
        assertThat(tenantRow(tenantId))
                .containsEntry("parking_enabled", true)
                .containsEntry("vehicle_number", "12가3456");

        patchTenant(tenantId, "{\"clearVehicleNumber\":true}").andExpect(status().isOk());
        assertThat(tenantRow(tenantId)).containsEntry("parking_enabled", true).containsEntry("vehicle_number", null);

        patchTenant(tenantId, "{\"parkingEnabled\":false}").andExpect(status().isOk());
        assertThat(tenantRow(tenantId)).containsEntry("parking_enabled", false);
    }

    @Test
    void 연_단위_계약의_시작일은_바꿀_수_없다() throws Exception {
        long oneTimeRoom = fixture.room(tenantUserId, propertyId, "301");
        long oneTime = fixture.tenant(new TenantRow(tenantUserId, propertyId, oneTimeRoom)
                .oneTime()
                .rent(6_000_000L, 50_000L)
                .period(LocalDate.of(2025, 3, 1), LocalDate.of(2026, 2, 28)));

        patchTenant(oneTime, "{\"startDate\":\"2025-04-01\"}")
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.type").value("/problems/tenant-one-time-start-date-immutable"));
        patchTenant(oneTime, "{\"startDate\":\"2025-03-01\",\"name\":\"같은시작일\"}")
                .andExpect(status().isOk());
        patchTenant(oneTime, "{\"endDate\":\"2025-02-28\",\"allowContractOverlap\":true}")
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.type").value("/problems/tenant-contract-date-invalid"));
    }

    @Test
    void 호실을_같은_건물의_다른_호실로_옮기고_기간이_겹치면_409를_반환한다() throws Exception {
        long vacantRoom = fixture.room(tenantUserId, propertyId, "102");
        long occupiedRoom = fixture.room(tenantUserId, propertyId, "103");
        fixture.tenant(new TenantRow(tenantUserId, propertyId, occupiedRoom)
                .name("기존계약")
                .period(LocalDate.of(2024, 6, 1), null));

        patchTenant(tenantId, "{\"roomNumber\":\"103\"}")
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.type").value("/problems/tenant-room-number-duplicated"));
        assertThat(tenantRow(tenantId).get("room_id")).isEqualTo(roomId);

        patchTenant(tenantId, "{\"roomNumber\":\"102\"}").andExpect(status().isOk());
        assertThat(tenantRow(tenantId).get("room_id")).isEqualTo(vacantRoom);
        // 이전 호실은 공실로 남는다.
        assertThat(fixture.row("rooms", "room_id", roomId).get("deleted_at")).isNull();
    }

    @Test
    void 기간을_바꾸면_현재_호실의_다른_계약과_겹치는지_확인한다() throws Exception {
        fixture.tenant(
                new TenantRow(tenantUserId, propertyId, roomId).name("다음계약").period(LocalDate.of(2025, 2, 1), null));

        patchTenant(tenantId, "{\"endDate\":\"2025-03-01\"}")
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.type").value("/problems/tenant-room-number-duplicated"));
        patchTenant(tenantId, "{\"endDate\":\"2025-01-31\"}").andExpect(status().isOk());
    }

    @Test
    void 명시적으로_승인한_기간_중복은_저장하고_다른_계약_불변식은_검증한다() throws Exception {
        long next = fixture.tenant(
                new TenantRow(tenantUserId, propertyId, roomId).name("다음계약").period(LocalDate.of(2025, 2, 1), null));
        patchTenant(tenantId, "{\"endDate\":\"2025-02-01\",\"allowContractOverlap\":false}")
                .andExpect(status().isConflict());
        patchTenant(tenantId, "{\"endDate\":\"2025-02-01\",\"allowContractOverlap\":true}")
                .andExpect(status().isOk());
        assertThat(tenantRow(tenantId).get("end_date").toString()).isEqualTo("2025-02-01");
        assertThat(tenantRow(next).get("start_date").toString()).isEqualTo("2025-02-01");
        // 이미 승인한 중복 기간을 건드리지 않는 일상 설정 변경은 다시 승인을 요구하지 않는다.
        patchTenant(tenantId, "{\"name\":\"중복 계약 이름 보정\"}").andExpect(status().isOk());
        patchTenant(tenantId, "{\"dueAlimtalkEnabled\":true}").andExpect(status().isOk());

        patchTenant(tenantId, "{\"endDate\":\"2023-12-31\",\"allowContractOverlap\":true}")
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.type").value("/problems/tenant-contract-date-invalid"));
    }

    @Test
    void 월주차_계약은_주차_외의_호실을_지정할_수_없다() throws Exception {
        long parkingRoom = fixture.room(tenantUserId, propertyId, null);
        long parkingTenant = fixture.tenant(new TenantRow(tenantUserId, propertyId, parkingRoom).parking(null));

        patchTenant(parkingTenant, "{\"roomNumber\":\"101\"}")
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.type").value("/problems/tenant-parking-invalid"));
        patchTenant(parkingTenant, "{\"roomNumber\":\"주차\",\"name\":\"월주차\"}").andExpect(status().isOk());
        assertThat(tenantRow(parkingTenant).get("room_id")).isEqualTo(parkingRoom);
    }

    @Test
    void 어드민이_임차인을_삭제한다() throws Exception {
        long policy = fixture.policy(tenantId, LocalDate.of(2024, 1, 1), 500_000L, 0L, 10);
        long payment = fixture.payment(
                tenantUserId, tenantId, LocalDate.of(2024, 1, 1), LocalDate.of(2024, 1, 10), 500_000L, "MANUAL", null);

        mockMvc.perform(delete("/v1/admin/tenants/" + tenantId).header(HttpHeaders.AUTHORIZATION, adminBearer))
                .andExpect(status().isNoContent());

        assertThat(tenantRow(tenantId).get("deleted_at")).isNotNull();
        // 청구 정책·납부는 과거 이력으로 보존하고, 일반 계약의 호실은 공실로 남는다.
        assertThat(fixture.row("tenant_billing_policies", "tenant_billing_policy_id", policy)
                        .get("deleted_at"))
                .isNull();
        assertThat(fixture.row("payments", "payment_id", payment).get("deleted_at"))
                .isNull();
        assertThat(fixture.row("rooms", "room_id", roomId).get("deleted_at")).isNull();
    }

    @Test
    void 월주차_호실에_다른_활성_계약이_남아_있으면_호실을_지우지_않는다() throws Exception {
        long parkingRoom = fixture.room(tenantUserId, propertyId, null);
        long first = fixture.tenant(new TenantRow(tenantUserId, propertyId, parkingRoom).parking(null));
        fixture.tenant(new TenantRow(tenantUserId, propertyId, parkingRoom).parking(null));

        mockMvc.perform(delete("/v1/admin/tenants/" + first).header(HttpHeaders.AUTHORIZATION, adminBearer))
                .andExpect(status().isNoContent());

        assertThat(fixture.row("rooms", "room_id", parkingRoom).get("deleted_at"))
                .isNull();
    }

    @Test
    void 존재하지_않는_임차인_삭제시_404를_반환한다() throws Exception {
        mockMvc.perform(delete("/v1/admin/tenants/999999999").header(HttpHeaders.AUTHORIZATION, adminBearer))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.type").value("/problems/tenant-not-found"));
    }

    @Test
    void 어드민이_다른_사용자의_임차인을_수정하고_삭제한다() throws Exception {
        long owner = fixture.user();
        long ownerRoom = fixture.room(owner, propertyId, "301");
        long ownerTenantId = fixture.tenant(
                new TenantRow(owner, propertyId, ownerRoom).name("다른소유자임차인").period(LocalDate.of(2024, 3, 1), null));

        patchTenant(ownerTenantId, "{\"name\":\"관리자수정\",\"dueAlimtalkEnabled\":true}")
                .andExpect(status().isOk());
        Map<String, Object> updated = tenantRow(ownerTenantId);
        assertThat(updated.get("name")).isEqualTo("관리자수정");
        assertThat(updated.get("due_alimtalk_enabled")).isEqualTo(true);
        assertThat(updated.get("user_id")).isEqualTo(owner);

        mockMvc.perform(delete("/v1/admin/tenants/" + ownerTenantId).header(HttpHeaders.AUTHORIZATION, adminBearer))
                .andExpect(status().isNoContent());
        assertThat(tenantRow(ownerTenantId).get("deleted_at")).isNotNull();
    }

    @Test
    void 삭제된_임차인의_수정은_404를_반환하고_알림톡_설정도_바꾸지_않는다() throws Exception {
        mockMvc.perform(delete("/v1/admin/tenants/" + tenantId).header(HttpHeaders.AUTHORIZATION, adminBearer))
                .andExpect(status().isNoContent());

        patchTenant(tenantId, "{\"dueAlimtalkEnabled\":true}")
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.type").value("/problems/tenant-not-found"));
        assertThat(tenantRow(tenantId).get("due_alimtalk_enabled")).isEqualTo(false);
    }

    private long longRunningTenant() {
        long room = fixture.room(tenantUserId, propertyId, "401");
        return fixture.tenant(new TenantRow(tenantUserId, propertyId, room).period(LocalDate.of(2024, 1, 1), null));
    }

    private ResultActions patchTenant(long id, String body) throws Exception {
        return mockMvc.perform(patch("/v1/admin/tenants/" + id)
                .header(HttpHeaders.AUTHORIZATION, adminBearer)
                .contentType(MediaType.APPLICATION_JSON)
                .content(body));
    }

    private Map<String, Object> tenantRow(long id) {
        return fixture.row("tenants", "tenant_id", id);
    }
}
