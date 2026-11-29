package com.landy.admin.presentation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

import jakarta.persistence.EntityManager;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.event.ApplicationEvents;
import org.springframework.test.context.event.RecordApplicationEvents;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.context.WebApplicationContext;
import org.testcontainers.junit.jupiter.Testcontainers;

import com.landy.admin.AdminApplication;
import com.landy.admin.domain.event.AdminFcmTokenDeactivatedEvent;
import com.landy.admin.domain.type.AdminPlatform;
import com.landy.admin.fixture.AdminAccountFixture;
import com.landy.admin.fixture.AdminFirebaseTestConfiguration;
import com.landy.admin.fixture.AdminRentalFixture;
import com.landy.admin.fixture.AdminRentalFixture.TenantRow;
import com.landy.admin.fixture.AdminSharedPostgres;
import com.landy.admin.global.auth.AdminJwtCodec;
import com.landy.admin.infra.fcm.AdminFcmClient;
import com.landy.admin.infra.persistence.AdminUserAccountRepository;

/**
 * 관리자 회원 삭제·탈퇴 보존 조회·후속 명령 차단을 같은 실제 Flyway 스키마에서 확인한다.
 *
 * <p>탈퇴는 관리자가 매핑하지 않은 사용자 소유 테이블·컬럼(지출·문자 등)까지 정리하므로 엔티티로 만든 H2 스키마가 아니라 운영과 같은
 * 스키마에서 실행한다. 테이블별 정리 범위는 {@code AdminUserDeletionSchemaCoveragePostgresTest}가 지킨다.
 */
@Testcontainers(disabledWithoutDocker = true)
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@SpringBootTest(
        classes = AdminApplication.class,
        properties = {"spring.flyway.enabled=true", "spring.jpa.hibernate.ddl-auto=validate"})
@Import(AdminFirebaseTestConfiguration.class)
@RecordApplicationEvents
@Transactional
class AdminUserDeletionControllerPostgresTest {

    static final AdminSharedPostgres.Database POSTGRES = AdminSharedPostgres.newDatabase();

    private static final LocalDateTime SEEDED_AT = LocalDateTime.of(2026, 1, 1, 9, 0);
    private static final LocalDateTime CUTOFF = LocalDateTime.of(2026, 10, 5, 9, 0);

    @Autowired
    private WebApplicationContext context;

    @Autowired
    private AdminUserAccountRepository adminUserAccountRepository;

    @Autowired
    private AdminJwtCodec adminJwtCodec;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private EntityManager entityManager;

    @Autowired
    private ApplicationEvents applicationEvents;

    @Autowired
    private JdbcClient jdbc;

    @MockitoBean
    private AdminFcmClient fcmClient;

    private AdminRentalFixture fixture;
    private long owner;
    private MockMvc mockMvc;
    private String adminBearer;
    private Long normalUserId;

    @DynamicPropertySource
    static void postgres(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
        registry.add("spring.datasource.driver-class-name", () -> "org.postgresql.Driver");
    }

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.webAppContextSetup(context).build();
        Long adminId = insertUser("01012345678", "GOOGLE");
        AdminAccountFixture.grantAdmin(adminUserAccountRepository, adminId);
        normalUserId = insertUser("01087654321", "KAKAO");
        fixture = new AdminRentalFixture(jdbc);
        owner = normalUserId;
        adminBearer = "Bearer " + adminJwtCodec.issue(adminId).accessToken();
        insertFcmToken(adminId, UUID.randomUUID().toString());
        applicationEvents.clear();
    }

    @Test
    void 어드민이_사용자를_삭제한다() throws Exception {
        String tokenValue = UUID.randomUUID().toString();
        insertFcmToken(normalUserId, tokenValue);

        mockMvc.perform(delete("/v1/admin/users/" + normalUserId).header(HttpHeaders.AUTHORIZATION, adminBearer))
                .andExpect(status().isNoContent());

        entityManager.flush();
        assertThat(jdbcTemplate.queryForObject(
                        "SELECT deleted_at FROM users WHERE user_id = ?", LocalDateTime.class, normalUserId))
                .isNotNull();
        assertThat(jdbcTemplate.queryForObject(
                        "SELECT count(*) FROM fcm_tokens WHERE user_id = ?", Integer.class, normalUserId))
                .isZero();
        assertThat(applicationEvents.stream(AdminFcmTokenDeactivatedEvent.class))
                .containsExactly(new AdminFcmTokenDeactivatedEvent(tokenValue, AdminPlatform.ANDROID));
        mockMvc.perform(get("/v1/admin/users/" + normalUserId).header(HttpHeaders.AUTHORIZATION, adminBearer))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.userId").value(normalUserId))
                .andExpect(jsonPath("$.deletedAt").isNotEmpty());
        mockMvc.perform(get("/v1/admin/users/" + normalUserId + "/fcm-tokens")
                        .header(HttpHeaders.AUTHORIZATION, adminBearer))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.fcmTokens").isEmpty())
                .andExpect(jsonPath("$.totalElements").value(0));
        mockMvc.perform(delete("/v1/admin/users/" + normalUserId).header(HttpHeaders.AUTHORIZATION, adminBearer))
                .andExpect(status().isNotFound());
    }

    @Test
    void retainedRegistrationIncludesEarlierDeletionsButNoLaterCreationOrOtherOwnerLabels() throws Exception {
        long main = fixture.property(owner, "보존 A", "원문 주소");
        long earlier = fixture.property(owner, "보존 B", "이전 삭제 주소");
        long late = fixture.property(owner, "탈퇴 후 등록", "사후 주소");
        created("properties", "property_id", late, CUTOFF.plusSeconds(1));
        long mainRoom = fixture.room(owner, main, "101");
        long earlyRoom = fixture.room(owner, main, "102");
        long priorRoom = fixture.room(owner, earlier, "301");
        long lateRoom = fixture.room(owner, late, "사후 호실");
        created("rooms", "room_id", lateRoom, CUTOFF.plusSeconds(1));
        long outsider = fixture.user();
        long outsiderProperty = fixture.property(outsider, "다른 소유자 비공개 건물", "외부 주소");
        long outsiderRoom = fixture.room(outsider, outsiderProperty, "외부 비공개 호실");
        long first = fixture.tenant(new TenantRow(owner, main, mainRoom)
                .name("등록 A")
                .rent(750000, 70000)
                .deposit(25000000));
        long second = fixture.tenant(new TenantRow(owner, main, earlyRoom).name("등록 B"));
        created("tenants", "tenant_id", first, CUTOFF);
        created("tenants", "tenant_id", second, CUTOFF.minusDays(20));
        long prior = fixture.tenant(new TenantRow(owner, earlier, priorRoom).name("등록 C"));
        long invalidRoom = fixture.tenant(new TenantRow(owner, main, outsiderRoom).name("등록 D"));
        long invalidProperty = fixture.tenant(new TenantRow(owner, outsiderProperty, outsiderRoom).name("등록 E"));
        long futureReference = fixture.tenant(new TenantRow(owner, late, lateRoom).name("등록 F"));
        long after = fixture.tenant(new TenantRow(owner, main, mainRoom).name("사후 임차인"));
        created("tenants", "tenant_id", after, CUTOFF.plusSeconds(1));
        long wrongOwner = fixture.tenant(new TenantRow(outsider, main, mainRoom).name("남의 임차인"));
        // 탈퇴 cascade와 계정의 clock은 같지 않으며 이전 개별 삭제 행도 보존 대상이다.
        deleted("properties", "property_id", main, CUTOFF.plusNanos(2000000));
        deleted("properties", "property_id", earlier, CUTOFF.minusDays(10));
        deleted("properties", "property_id", late, CUTOFF.plusSeconds(2));
        deleted("rooms", "room_id", mainRoom, CUTOFF.plusNanos(3000000));
        deleted("rooms", "room_id", earlyRoom, CUTOFF.minusDays(10));
        deleted("rooms", "room_id", priorRoom, CUTOFF.minusDays(10));
        for (long id : List.of(first, invalidRoom, invalidProperty, futureReference, after, wrongOwner))
            deleted("tenants", "tenant_id", id, CUTOFF.plusNanos(4000000));
        deleted("tenants", "tenant_id", second, CUTOFF.minusDays(10));
        deleted("tenants", "tenant_id", prior, CUTOFF.minusDays(10));
        jdbc.sql(
                        "UPDATE users SET role='ADMIN', notify_due=false, notify_overdue=true, deleted_at=:cutoff WHERE user_id=:id")
                .param("cutoff", CUTOFF)
                .param("id", owner)
                .update();
        String path = "/v1/admin/users/" + owner;
        mockMvc.perform(get(path).header(HttpHeaders.AUTHORIZATION, adminBearer))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.role").value("ADMIN"))
                .andExpect(jsonPath("$.notifyDue").value(false))
                .andExpect(jsonPath("$.notifyOverdue").value(true))
                .andExpect(jsonPath("$.deletedAt").value("2026-10-05T09:00:00"));
        mockMvc.perform(get(path + "/properties").header(HttpHeaders.AUTHORIZATION, adminBearer))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.properties.length()").value(2))
                .andExpect(jsonPath("$.properties[0].propertyId").value(main))
                .andExpect(jsonPath("$.properties[0].activeTenantCount").value(0))
                .andExpect(jsonPath("$.properties[0].retainedTenantCount").value(3))
                .andExpect(jsonPath("$.properties[1].propertyId").value(earlier))
                .andExpect(jsonPath("$.properties[1].retainedTenantCount").value(1));
        long[] retained = {first, second, prior, invalidRoom, invalidProperty, futureReference};
        for (int index = 0; index < retained.length; index++) {
            mockMvc.perform(get(path + "/tenants")
                            .header(HttpHeaders.AUTHORIZATION, adminBearer)
                            .param("page", String.valueOf(index + 1))
                            .param("size", "1")
                            .param("sort", "tenantId,asc"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.totalElements").value(6))
                    .andExpect(jsonPath("$.tenants[0].tenantId").value(retained[index]));
        }
        mockMvc.perform(get(path + "/tenants")
                        .header(HttpHeaders.AUTHORIZATION, adminBearer)
                        .param("page", "2")
                        .param("size", "1")
                        .param("sort", "createdAt,desc"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.tenants[0].tenantId").value(second));
        mockMvc.perform(get(path + "/tenants")
                        .header(HttpHeaders.AUTHORIZATION, adminBearer)
                        .param("sort", "deletedAt,desc"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.type").value("/problems/query-param-invalid"));
        mockMvc.perform(get(path + "/tenants")
                        .header(HttpHeaders.AUTHORIZATION, adminBearer)
                        .param("tenantId", String.valueOf(first)))
                .andExpect(jsonPath("$.tenants[0].roomNumber").value("101"))
                .andExpect(jsonPath("$.tenants[0].rentPrice").value(750000))
                .andExpect(jsonPath("$.tenants[0].maintenanceFee").value(70000))
                .andExpect(jsonPath("$.tenants[0].depositAmount").value(25000000))
                .andExpect(jsonPath("$.tenants[0].createdAt").value("2026-10-05T09:00:00"))
                .andExpect(jsonPath("$.tenants[0].deletedAt").value("2026-10-05T09:00:00.004"));
        for (long id : List.of(invalidRoom, invalidProperty, futureReference)) {
            var response = mockMvc.perform(get(path + "/tenants")
                            .header(HttpHeaders.AUTHORIZATION, adminBearer)
                            .param("tenantId", String.valueOf(id)))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.totalElements").value(1))
                    .andExpect(jsonPath("$.tenants[0].roomNumber").doesNotExist());
            if (id == invalidProperty || id == futureReference) {
                response.andExpect(jsonPath("$.tenants[0].propertyName").doesNotExist());
            }
        }
        mockMvc.perform(get(path + "/tenants")
                        .header(HttpHeaders.AUTHORIZATION, adminBearer)
                        .param("propertyId", String.valueOf(main)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(3));
        mockMvc.perform(get(path + "/tenants")
                        .header(HttpHeaders.AUTHORIZATION, adminBearer)
                        .param("keyword", "주차"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(0));
        mockMvc.perform(get("/v1/admin/tenants")
                        .header(HttpHeaders.AUTHORIZATION, adminBearer)
                        .param("userId", String.valueOf(owner)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(0));
        mockMvc.perform(get("/v1/admin/properties")
                        .header(HttpHeaders.AUTHORIZATION, adminBearer)
                        .param("userId", String.valueOf(owner)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(0));
        mockMvc.perform(get("/v1/admin/tenants/" + first).header(HttpHeaders.AUTHORIZATION, adminBearer))
                .andExpect(status().isNotFound());
    }

    @Test
    void withdrawnFcmIsEmptyEvenForDanglingTokenAndCommandsHaveNoExternalEffect() throws Exception {
        var key = new org.springframework.jdbc.support.GeneratedKeyHolder();
        jdbc.sql("""
                INSERT INTO fcm_tokens(user_id,value,platform,silent_wakeup_subscribed,created_at,updated_at)
                VALUES (:owner,:value,'ANDROID',false,:created,:created)
                """)
                .param("owner", owner)
                .param("value", UUID.randomUUID().toString())
                .param("created", CUTOFF.minusDays(1))
                .update(key, "fcm_token_id");
        long token = key.getKeyAs(Number.class).longValue();
        deleted("users", "user_id", owner, CUTOFF);
        String path = "/v1/admin/users/" + owner;
        mockMvc.perform(get(path + "/fcm-tokens").header(HttpHeaders.AUTHORIZATION, adminBearer))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(0))
                .andExpect(jsonPath("$.fcmTokens").isEmpty());
        String tokenPath = "/v1/admin/fcm-tokens/" + token;
        mockMvc.perform(post(tokenPath + "/test-messages")
                        .header(HttpHeaders.AUTHORIZATION, adminBearer)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"title\":\"차단\",\"body\":\"보관\"}"))
                .andExpect(status().isNotFound());
        mockMvc.perform(post(tokenPath + "/silent-messages").header(HttpHeaders.AUTHORIZATION, adminBearer))
                .andExpect(status().isNotFound());
        mockMvc.perform(patch(tokenPath + "/silent-wakeup-subscription")
                        .header(HttpHeaders.AUTHORIZATION, adminBearer)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"subscribed\":true}"))
                .andExpect(status().isNotFound());
        mockMvc.perform(delete(tokenPath).header(HttpHeaders.AUTHORIZATION, adminBearer))
                .andExpect(status().isNotFound());
        assertThat(jdbc.sql("SELECT count(*) FROM fcm_tokens WHERE fcm_token_id=:id AND deleted_at IS NULL")
                        .param("id", token)
                        .query(Long.class)
                        .single())
                .isEqualTo(1);
        assertThat(jdbc.sql("SELECT count(*) FROM notifications WHERE user_id=:id")
                        .param("id", owner)
                        .query(Long.class)
                        .single())
                .isZero();
        verifyNoInteractions(fcmClient);
        jdbc.sql("DELETE FROM fcm_tokens WHERE user_id=:id").param("id", owner).update();
        mockMvc.perform(get(path + "/fcm-tokens").header(HttpHeaders.AUTHORIZATION, adminBearer))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.fcmTokens").isEmpty());
    }

    private void deleted(String table, String key, long id, LocalDateTime time) {
        jdbc.sql("UPDATE " + table + " SET deleted_at=:time WHERE " + key + "=:id")
                .param("time", time)
                .param("id", id)
                .update();
    }

    private void created(String table, String key, long id, LocalDateTime time) {
        jdbc.sql("UPDATE " + table + " SET created_at=:time WHERE " + key + "=:id")
                .param("time", time)
                .param("id", id)
                .update();
    }

    private Long insertUser(String phone, String provider) {
        String email = UUID.randomUUID() + "@example.com";
        jdbcTemplate.update("""
                INSERT INTO users (phone, provider, email, user_status, notify_due, alimtalk_enabled, notify_overdue,
                                   notify_contract_expiry, created_at, updated_at)
                VALUES (?, ?, ?, 'VERIFIED', TRUE, TRUE, TRUE, TRUE, ?, ?)
                """, phone, provider, email, SEEDED_AT, SEEDED_AT);
        return jdbcTemplate.queryForObject("SELECT user_id FROM users WHERE email = ?", Long.class, email);
    }

    private void insertFcmToken(Long userId, String value) {
        jdbcTemplate.update("""
                INSERT INTO fcm_tokens (user_id, value, platform, silent_wakeup_subscribed, created_at, updated_at)
                VALUES (?, ?, 'ANDROID', FALSE, ?, ?)
                """, userId, value, SEEDED_AT, SEEDED_AT);
    }
}
