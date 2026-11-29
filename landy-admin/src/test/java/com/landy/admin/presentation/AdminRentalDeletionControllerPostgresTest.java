package com.landy.admin.presentation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Map;

import jakarta.persistence.EntityManager;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.context.WebApplicationContext;
import org.testcontainers.junit.jupiter.Testcontainers;

import com.landy.admin.AdminApplication;
import com.landy.admin.fixture.AdminFirebaseTestConfiguration;
import com.landy.admin.fixture.AdminRentalFixture;
import com.landy.admin.fixture.AdminRentalFixture.TenantRow;
import com.landy.admin.fixture.AdminSharedPostgres;
import com.landy.admin.fixture.PerRequestPersistenceContextFilter;
import com.landy.admin.global.auth.AdminJwtCodec;

/**
 * 관리자 건물·월주차 임차인 삭제가 정기 지출을 다음 날부터 정리하는지 HTTP로 확인한다.
 *
 * <p>정기 지출 행은 사용자 경로가 만드는 모든 컬럼을 채워야 하는데 관리자는 종료에 쓰는 일부 컬럼만 매핑하므로, 엔티티로 만든 H2
 * 스키마가 아니라 운영과 같은 Flyway 스키마에서 실행한다. 나머지 건물·임차인 HTTP 계약은 {@link AdminPropertyControllerTest}와
 * {@link AdminTenantControllerTest}가 본다.
 */
@Testcontainers(disabledWithoutDocker = true)
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@SpringBootTest(
        classes = AdminApplication.class,
        properties = {"spring.flyway.enabled=true", "spring.jpa.hibernate.ddl-auto=validate"})
@Import(AdminFirebaseTestConfiguration.class)
@Transactional
class AdminRentalDeletionControllerPostgresTest {

    static final AdminSharedPostgres.Database POSTGRES = AdminSharedPostgres.newDatabase();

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
    private Long adminId;
    private Long ownerId;
    private Long propertyId;

    @DynamicPropertySource
    static void postgres(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
        registry.add("spring.datasource.driver-class-name", () -> "org.postgresql.Driver");
    }

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.webAppContextSetup(context)
                .addFilters(new PerRequestPersistenceContextFilter(entityManager))
                .build();
        fixture = new AdminRentalFixture(jdbcClient);
        adminId = fixture.admin();
        adminBearer = "Bearer " + adminJwtCodec.issue(adminId).accessToken();
        ownerId = fixture.user();
        propertyId = fixture.property(ownerId, "역삼동 원룸", "서울 강남구 테헤란로 1");
    }

    @Test
    void 건물을_삭제하면_남은_호실과_건물_호실의_정기_지출을_다음_날부터_정리한다() throws Exception {
        LocalDate today = LocalDate.now(SEOUL);
        fixture.property(ownerId, "남은 건물", null);
        long vacantRoom = fixture.room(ownerId, propertyId, "101");
        long roomExpense = fixture.recurringExpense(ownerId, propertyId, vacantRoom, today.minusMonths(1), null);
        // 분할된 묶음은 최초 규칙의 적용 구간이 분할 규칙 시작일에서 끝난다(expenses_recurrence_period_exclusion).
        long propertyExpense =
                fixture.recurringExpense(ownerId, propertyId, null, today.minusMonths(3), today.plusDays(10));
        long splitSegment =
                fixture.expenseSegment(ownerId, propertyId, null, propertyExpense, today.plusDays(10), null);
        long futureSkip = fixture.expenseException(propertyExpense, today.plusDays(1));
        long otherProperty = fixture.property(ownerId, "다른 건물", null);
        long otherExpense = fixture.recurringExpense(ownerId, otherProperty, null, today.minusMonths(1), null);

        mockMvc.perform(delete("/v1/admin/properties/" + propertyId).header(HttpHeaders.AUTHORIZATION, adminBearer))
                .andExpect(status().isNoContent());

        assertThat(fixture.row("properties", "property_id", propertyId).get("deleted_at"))
                .isNotNull();
        assertThat(fixture.row("rooms", "room_id", vacantRoom).get("deleted_at"))
                .isNotNull();
        for (long root : new long[] {roomExpense, propertyExpense}) {
            Map<String, Object> rule = fixture.row("expenses", "expense_id", root);
            assertThat(AdminRentalFixture.date(rule.get("recurrence_terminated_on")))
                    .isEqualTo(today);
            assertThat(AdminRentalFixture.date(rule.get("recurrence_effective_to")))
                    .isEqualTo(today.plusDays(1));
        }
        // 종료일 뒤에 시작하는 분할 규칙과 종료일 이후 예외는 soft delete한다.
        assertThat(fixture.row("expenses", "expense_id", splitSegment).get("deleted_at"))
                .isNotNull();
        assertThat(fixture.row("expense_exceptions", "expense_exception_id", futureSkip)
                        .get("deleted_at"))
                .isNotNull();
        // 다른 건물의 정기 지출은 그대로다.
        assertThat(fixture.row("expenses", "expense_id", otherExpense))
                .containsEntry("recurrence_terminated_on", null)
                .containsEntry("recurrence_effective_to", null)
                .containsEntry("deleted_at", null);
    }

    @Test
    void 건물_삭제는_해당_연결만_정리하고_관리_연락처와_다른_건물_연결을_보존한다() throws Exception {
        long otherProperty = fixture.property(ownerId, "다른 건물", null);
        long contactId =
                jdbcClient.sql("""
                INSERT INTO management_contacts (user_id, name, phone, created_at, updated_at)
                VALUES (:owner, '전기 업체', '0212345678', now(), now()) RETURNING management_contact_id
                """).param("owner", ownerId).query(Long.class).single();
        for (long linkedProperty : new long[] {propertyId, otherProperty}) {
            jdbcClient
                    .sql("""
                    INSERT INTO management_contact_properties (management_contact_id, property_id, created_at, updated_at)
                    VALUES (:contact, :property, now(), now())
                    """)
                    .param("contact", contactId)
                    .param("property", linkedProperty)
                    .update();
        }

        mockMvc.perform(delete("/v1/admin/properties/" + propertyId).header(HttpHeaders.AUTHORIZATION, adminBearer))
                .andExpect(status().isNoContent());

        assertThat(fixture.row("management_contacts", "management_contact_id", contactId)
                        .get("deleted_at"))
                .isNull();
        assertThat(jdbcClient
                        .sql("""
                SELECT property_id FROM management_contact_properties
                WHERE management_contact_id = :contact AND deleted_at IS NULL
                """)
                        .param("contact", contactId)
                        .query(Long.class)
                        .list())
                .containsExactly(otherProperty);
        assertThat(jdbcClient
                        .sql("""
                SELECT deleted_at IS NOT NULL AND updated_at >= deleted_at FROM management_contact_properties
                WHERE management_contact_id = :contact AND property_id = :property
                """)
                        .param("contact", contactId)
                        .param("property", propertyId)
                        .query(Boolean.class)
                        .single())
                .isTrue();
    }

    @Test
    void 월주차_계약을_삭제하면_전용_호실과_그_정기_지출을_다음_날부터_정리한다() throws Exception {
        LocalDate today = LocalDate.now(SEOUL);
        // 관리자가 소유한 건물에 일반 호실 임차인과 월주차 임차인이 함께 있다.
        long adminProperty = fixture.property(adminId, "관리자 건물", null);
        long room = fixture.room(adminId, adminProperty, "101");
        fixture.tenant(new TenantRow(adminId, adminProperty, room)
                .deposit(10_000_000L)
                .period(LocalDate.of(2024, 1, 1), LocalDate.of(2025, 1, 1)));
        long parkingRoom = fixture.room(adminId, adminProperty, null);
        long parkingTenant = fixture.tenant(new TenantRow(adminId, adminProperty, parkingRoom).parking("12가3456"));
        long roomExpense = fixture.recurringExpense(adminId, adminProperty, parkingRoom, today.minusMonths(2), null);
        long futureSkip = fixture.expenseException(roomExpense, today.plusDays(5));
        long pastSkip = fixture.expenseException(roomExpense, today.minusDays(5));
        long propertyExpense = fixture.recurringExpense(adminId, adminProperty, null, today.minusMonths(2), null);

        mockMvc.perform(delete("/v1/admin/tenants/" + parkingTenant).header(HttpHeaders.AUTHORIZATION, adminBearer))
                .andExpect(status().isNoContent());

        assertThat(fixture.row("rooms", "room_id", parkingRoom).get("deleted_at"))
                .isNotNull();
        Map<String, Object> terminated = fixture.row("expenses", "expense_id", roomExpense);
        assertThat(AdminRentalFixture.date(terminated.get("recurrence_terminated_on")))
                .isEqualTo(today);
        assertThat(AdminRentalFixture.date(terminated.get("recurrence_effective_to")))
                .isEqualTo(today.plusDays(1));
        assertThat(terminated.get("deleted_at")).isNull();
        assertThat(fixture.row("expense_exceptions", "expense_exception_id", futureSkip)
                        .get("deleted_at"))
                .isNotNull();
        assertThat(fixture.row("expense_exceptions", "expense_exception_id", pastSkip)
                        .get("deleted_at"))
                .isNull();
        // 같은 건물의 건물 단위 정기 지출은 건드리지 않는다.
        assertThat(fixture.row("expenses", "expense_id", propertyExpense))
                .containsEntry("recurrence_terminated_on", null)
                .containsEntry("recurrence_effective_to", null);
    }
}
