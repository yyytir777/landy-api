package com.landy.admin.presentation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.Date;
import java.util.Map;
import java.util.UUID;

import jakarta.persistence.EntityManager;

import org.hamcrest.Matchers;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationEvent;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.event.ApplicationEvents;
import org.springframework.test.context.event.RecordApplicationEvents;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.context.WebApplicationContext;

import com.jayway.jsonpath.JsonPath;

import io.jsonwebtoken.Claims;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;

import com.landy.admin.AdminApplication;
import com.landy.admin.domain.type.UserRole;
import com.landy.admin.fixture.AdminAccountFixture;
import com.landy.admin.fixture.AdminFirebaseTestConfiguration;
import com.landy.admin.global.auth.AdminJwtCodec;
import com.landy.admin.infra.fcm.AdminFcmClient;
import com.landy.admin.infra.persistence.AdminRefreshTokenRepository;
import com.landy.admin.infra.persistence.AdminUserAccountRepository;

/**
 * 관리자 사용자 API의 HTTP 응답과 users·하위 행 변경을 실제 컨텍스트에서 확인한다. 데이터는 사용자 경로 타입 없이 SQL로 심는다.
 * refresh 토큰 upsert는 PostgreSQL 전용 문법이라 여기서는 호출 값만 확인하고 실제 저장은 PostgreSQL 테스트가 본다.
 */
@SpringBootTest(classes = AdminApplication.class)
@Import(AdminFirebaseTestConfiguration.class)
@RecordApplicationEvents
@Transactional
class AdminUserControllerTest {

    private static final LocalDateTime SEEDED_AT = LocalDateTime.of(2026, 1, 1, 9, 0);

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

    @MockitoBean
    private AdminRefreshTokenRepository refreshTokenRepository;

    @MockitoBean
    private AdminFcmClient adminFcmClient;

    @Value("${jwt.key}")
    private String jwtKey;

    private MockMvc mockMvc;
    private String adminBearer;
    private String adminEmail;
    private String normalUserEmail;
    private Long adminId;
    private Long normalUserId;
    private Long adminFcmTokenId;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.webAppContextSetup(context).build();
        adminEmail = UUID.randomUUID() + "@example.com";
        adminId = insertUser(adminEmail, "01012345678", "GOOGLE", "VERIFIED");
        AdminAccountFixture.grantAdmin(adminUserAccountRepository, adminId);
        normalUserEmail = UUID.randomUUID() + "@example.com";
        normalUserId = insertUser(normalUserEmail, "01087654321", "KAKAO", "VERIFIED");
        adminBearer = "Bearer " + adminJwtCodec.issue(adminId).accessToken();
        adminFcmTokenId = insertFcmToken(adminId, UUID.randomUUID().toString(), "ANDROID");
        applicationEvents.clear();
    }

    @Test
    void 어드민이_사용자_목록을_조회한다() throws Exception {
        mockMvc.perform(get("/v1/admin/users").header(HttpHeaders.AUTHORIZATION, adminBearer))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.users").isArray())
                .andExpect(jsonPath("$.users.length()").value(Matchers.greaterThanOrEqualTo(2)))
                .andExpect(jsonPath("$.users[0].email").value(normalUserEmail))
                .andExpect(jsonPath("$.users[0].phone").value("01087654321"))
                .andExpect(jsonPath("$.users[0].provider").value("KAKAO"))
                .andExpect(jsonPath("$.users[0].role").value("USER"))
                .andExpect(jsonPath("$.users[0].status").value("VERIFIED"))
                .andExpect(jsonPath("$.users[0].fcmPlatforms").isArray())
                .andExpect(jsonPath("$.users[0].fcmPlatforms").isEmpty())
                .andExpect(jsonPath("$.totalElements").value(Matchers.greaterThanOrEqualTo(2)))
                .andExpect(jsonPath("$.page").value(0))
                .andExpect(jsonPath("$.size").value(20));
    }

    @Test
    void 어드민이_사용자_상세를_조회한다() throws Exception {
        mockMvc.perform(get("/v1/admin/users/" + adminId).header(HttpHeaders.AUTHORIZATION, adminBearer))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.userId").value(adminId))
                .andExpect(jsonPath("$.email").value(adminEmail))
                .andExpect(jsonPath("$.phone").value("01012345678"))
                .andExpect(jsonPath("$.provider").value("GOOGLE"))
                .andExpect(jsonPath("$.notifyDue").value(true))
                .andExpect(jsonPath("$.alimtalkEnabled").value(true))
                .andExpect(jsonPath("$.status").value("VERIFIED"))
                .andExpect(jsonPath("$.role").value("ADMIN"))
                .andExpect(jsonPath("$.updatedAt").exists());
    }

    @Test
    void 어드민이_role_필터로_사용자를_조회한다() throws Exception {
        mockMvc.perform(get("/v1/admin/users").param("role", "ADMIN").header(HttpHeaders.AUTHORIZATION, adminBearer))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.users[*].role", Matchers.everyItem(Matchers.is("ADMIN"))));
    }

    @Test
    void 어드민이_status_필터로_사용자를_조회한다() throws Exception {
        insertUser(UUID.randomUUID() + "@example.com", null, "KAKAO", "DRAFT");
        insertUser(UUID.randomUUID() + "@example.com", "01011112222", "GOOGLE", "ONBOARDED");

        for (String userStatus : new String[] {"DRAFT", "VERIFIED", "ONBOARDED"}) {
            mockMvc.perform(get("/v1/admin/users")
                            .param("status", userStatus)
                            .header(HttpHeaders.AUTHORIZATION, adminBearer))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.users").isNotEmpty())
                    .andExpect(jsonPath("$.users[*].status", Matchers.everyItem(Matchers.is(userStatus))));
        }
    }

    @Test
    void 알_수_없는_provider_필터는_400을_반환한다() throws Exception {
        mockMvc.perform(get("/v1/admin/users")
                        .param("provider", "NAVER")
                        .header(HttpHeaders.AUTHORIZATION, adminBearer))
                .andExpect(status().isBadRequest());
    }

    @Test
    void 존재하지_않는_사용자_조회시_404를_반환한다() throws Exception {
        mockMvc.perform(get("/v1/admin/users/999999999").header(HttpHeaders.AUTHORIZATION, adminBearer))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.type").value("/problems/user-not-found"));
    }

    @Test
    void 탈퇴_사용자는_상세와_보존내역을_읽고_토큰과_변경명령은_허용하지_않는다() throws Exception {
        // 불완전 정리의 잔존 토큰이 있어도 읽기와 운영 명령 모두 토큰 값을 노출하지 않는다.
        Long remainingTokenId = insertFcmToken(normalUserId, UUID.randomUUID().toString(), "IOS");
        jdbcTemplate.update("UPDATE users SET deleted_at = ? WHERE user_id = ?", SEEDED_AT, normalUserId);
        entityManager.clear();
        Map<String, Object> before = userRow(normalUserId);

        for (String accountState : new String[] {"ALL", "WITHDRAWN"}) {
            mockMvc.perform(get("/v1/admin/users")
                            .param("userId", normalUserId.toString())
                            .param("accountState", accountState)
                            .header(HttpHeaders.AUTHORIZATION, adminBearer))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.users.length()").value(1))
                    .andExpect(jsonPath("$.users[0].userId").value(normalUserId))
                    .andExpect(jsonPath("$.users[0].deletedAt").value("2026-01-01T09:00:00"));
        }

        String userPath = "/v1/admin/users/" + normalUserId;
        mockMvc.perform(get(userPath).header(HttpHeaders.AUTHORIZATION, adminBearer))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.userId").value(normalUserId))
                .andExpect(jsonPath("$.deletedAt").value("2026-01-01T09:00:00"));
        mockMvc.perform(get(userPath + "/properties").header(HttpHeaders.AUTHORIZATION, adminBearer))
                .andExpect(status().isOk());
        mockMvc.perform(get(userPath + "/tenants").header(HttpHeaders.AUTHORIZATION, adminBearer))
                .andExpect(status().isOk());
        mockMvc.perform(get(userPath + "/fcm-tokens").header(HttpHeaders.AUTHORIZATION, adminBearer))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(0))
                .andExpect(jsonPath("$.fcmTokens").isEmpty());
        for (MockHttpServletRequestBuilder request : new MockHttpServletRequestBuilder[] {
            patch(userPath + "/role").contentType(MediaType.APPLICATION_JSON).content("{\"role\":\"ADMIN\"}"),
            patch(userPath + "/notify-settings")
                    .contentType(MediaType.APPLICATION_JSON)
                    .content("{\"notifyDue\":false,\"notifyOverdue\":false,\"notifyContractExpiry\":false}"),
            patch(userPath + "/alimtalk")
                    .contentType(MediaType.APPLICATION_JSON)
                    .content("{\"alimtalkEnabled\":false}"),
            delete(userPath),
            post(userPath + "/impersonation-tokens")
        }) {
            mockMvc.perform(request.header(HttpHeaders.AUTHORIZATION, adminBearer))
                    .andExpect(status().isNotFound())
                    .andExpect(jsonPath("$.type").value("/problems/user-not-found"));
        }
        for (MockHttpServletRequestBuilder request : new MockHttpServletRequestBuilder[] {
            post("/v1/admin/fcm-tokens/" + remainingTokenId + "/test-messages")
                    .contentType(MediaType.APPLICATION_JSON)
                    .content("{\"title\":\"보관\",\"body\":\"차단\"}"),
            post("/v1/admin/fcm-tokens/" + remainingTokenId + "/silent-messages"),
            patch("/v1/admin/fcm-tokens/" + remainingTokenId + "/silent-wakeup-subscription")
                    .contentType(MediaType.APPLICATION_JSON)
                    .content("{\"subscribed\":true}"),
            delete("/v1/admin/fcm-tokens/" + remainingTokenId)
        }) {
            mockMvc.perform(request.header(HttpHeaders.AUTHORIZATION, adminBearer))
                    .andExpect(status().isNotFound())
                    .andExpect(jsonPath("$.type").value("/problems/fcm-token-not-found"));
        }

        assertThat(userRow(normalUserId)).isEqualTo(before);
        verifyNoInteractions(adminFcmClient);
        assertThat(jdbcTemplate.queryForObject("SELECT role FROM users WHERE user_id = ?", String.class, normalUserId))
                .isEqualTo("USER");
        assertThat(jdbcTemplate.queryForObject(
                        "SELECT count(*) FROM fcm_tokens WHERE fcm_token_id = ? AND deleted_at IS NULL",
                        Long.class,
                        remainingTokenId))
                .isEqualTo(1L);
        verify(refreshTokenRepository, never()).upsertActiveToken(anyLong(), anyString(), any());
        assertThat(applicationEvents.stream(Object.class).filter(event -> !(event instanceof ApplicationEvent)))
                .isEmpty();
    }

    @Test
    void 탈퇴한_관리자는_기존_토큰으로_전체와_탈퇴_사용자_목록을_조회할_수_없다() throws Exception {
        jdbcTemplate.update("UPDATE users SET deleted_at = ? WHERE user_id = ?", SEEDED_AT, adminId);
        entityManager.clear();

        for (String accountState : new String[] {"ALL", "WITHDRAWN"}) {
            mockMvc.perform(get("/v1/admin/users")
                            .param("accountState", accountState)
                            .header(HttpHeaders.AUTHORIZATION, adminBearer))
                    .andExpect(status().isNotFound())
                    .andExpect(jsonPath("$.type").value("/problems/user-not-found"));
        }
    }

    @Test
    void 어드민이_사용자의_임차인_목록을_조회한다() throws Exception {
        Long roomId = insertRoom(adminId, 1L, "101");
        insertTenant(adminId, 1L, roomId, "ROOM", "2027-01-01");
        Long parkingRoomId = insertRoom(adminId, 1L, null);
        insertTenant(adminId, 1L, parkingRoomId, "PARKING", null);

        mockMvc.perform(get("/v1/admin/users/" + adminId + "/tenants").header(HttpHeaders.AUTHORIZATION, adminBearer))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.tenants.length()").value(2))
                .andExpect(jsonPath("$.tenants[*].userId", Matchers.everyItem(Matchers.is(adminId.intValue()))))
                .andExpect(jsonPath("$.tenants[*].roomNumber", Matchers.containsInAnyOrder("101", "주차")))
                .andExpect(
                        jsonPath("$.tenants[?(@.contractType == 'ROOM')].phone").value("01012345678"))
                .andExpect(jsonPath("$.tenants[?(@.contractType == 'ROOM')].depositAmount")
                        .value(10000000))
                .andExpect(jsonPath("$.tenants[?(@.contractType == 'ROOM')].billingTiming")
                        .value("PREPAID"))
                .andExpect(jsonPath("$.tenants[?(@.contractType == 'ROOM')].rentChargeFrequency")
                        .value("MONTHLY"))
                .andExpect(jsonPath("$.tenants[?(@.contractType == 'ROOM')].startDate")
                        .value("2026-01-01"))
                .andExpect(jsonPath("$.tenants[?(@.contractType == 'ROOM')].endDate")
                        .value("2027-01-01"))
                .andExpect(jsonPath("$.tenants[?(@.contractType == 'PARKING')].parkingEnabled")
                        .value(true))
                .andExpect(jsonPath("$.tenants[?(@.contractType == 'PARKING')].vehicleNumber")
                        .value("12가3456"))
                // null 필드는 생략한다.
                .andExpect(jsonPath("$.tenants[?(@.contractType == 'PARKING')].endDate")
                        .isEmpty())
                .andExpect(jsonPath("$.page").value(0))
                .andExpect(jsonPath("$.size").value(20))
                .andExpect(jsonPath("$.totalElements").value(2));
    }

    @Test
    void 활성_호실이_없는_임차인이_있으면_500을_반환한다() throws Exception {
        Long roomId = insertRoom(adminId, 1L, "101");
        insertTenant(adminId, 1L, roomId, "ROOM", null);
        jdbcTemplate.update("UPDATE rooms SET deleted_at = ? WHERE room_id = ?", SEEDED_AT, roomId);

        mockMvc.perform(get("/v1/admin/users/" + adminId + "/tenants").header(HttpHeaders.AUTHORIZATION, adminBearer))
                .andExpect(status().isInternalServerError())
                .andExpect(jsonPath("$.type").value("/problems/internal-error"));
    }

    @Test
    void 어드민이_사용자의_FCM_토큰_목록을_조회한다() throws Exception {
        mockMvc.perform(get("/v1/admin/users/" + adminId + "/fcm-tokens")
                        .header(HttpHeaders.AUTHORIZATION, adminBearer))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.fcmTokens").isArray())
                .andExpect(jsonPath("$.fcmTokens[0].fcmTokenId").value(adminFcmTokenId))
                .andExpect(jsonPath("$.fcmTokens[0].userId").value(adminId))
                .andExpect(jsonPath("$.fcmTokens[0].value").value(Matchers.endsWith("...")))
                .andExpect(jsonPath("$.fcmTokens[0].platform").value("ANDROID"))
                .andExpect(jsonPath("$.fcmTokens[0].silentWakeupSubscribed").value(false))
                .andExpect(jsonPath("$.fcmTokens[0].createdAt").value("2026-01-01T09:00:00"))
                .andExpect(jsonPath("$.fcmTokens[0].updatedAt").value("2026-01-01T09:00:00"))
                .andExpect(jsonPath("$.totalElements").value(1));
    }

    @Test
    void 사용자_하위_목록은_21번째_항목까지_다음_페이지로_조회한다() throws Exception {
        Long firstRoomId = insertRoom(adminId, 1L, "page-room-0");
        insertTenant(adminId, 1L, firstRoomId, "ROOM", null);
        for (int index = 1; index < 21; index++) {
            insertTenant(adminId, 1L, insertRoom(adminId, 1L, "page-room-" + index), "ROOM", null);
            insertFcmToken(adminId, UUID.randomUUID().toString(), "ANDROID");
        }

        mockMvc.perform(get("/v1/admin/users/" + adminId + "/tenants")
                        .param("page", "1")
                        .header(HttpHeaders.AUTHORIZATION, adminBearer))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.tenants.length()").value(20))
                .andExpect(jsonPath("$.tenants[0].roomNumber").value("page-room-20"))
                .andExpect(jsonPath("$.page").value(0))
                .andExpect(jsonPath("$.size").value(20))
                .andExpect(jsonPath("$.totalElements").value(21));
        mockMvc.perform(get("/v1/admin/users/" + adminId + "/tenants")
                        .param("page", "2")
                        .header(HttpHeaders.AUTHORIZATION, adminBearer))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.tenants.length()").value(1))
                .andExpect(jsonPath("$.tenants[0].roomNumber").value("page-room-0"))
                .andExpect(jsonPath("$.page").value(1))
                .andExpect(jsonPath("$.totalElements").value(21));
        mockMvc.perform(get("/v1/admin/users/" + adminId + "/fcm-tokens")
                        .param("page", "1")
                        .header(HttpHeaders.AUTHORIZATION, adminBearer))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.fcmTokens.length()").value(20))
                .andExpect(jsonPath("$.page").value(0))
                .andExpect(jsonPath("$.size").value(20))
                .andExpect(jsonPath("$.totalElements").value(21));
        mockMvc.perform(get("/v1/admin/users/" + adminId + "/fcm-tokens")
                        .param("page", "2")
                        .header(HttpHeaders.AUTHORIZATION, adminBearer))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.fcmTokens.length()").value(1))
                .andExpect(jsonPath("$.fcmTokens[0].fcmTokenId").value(adminFcmTokenId))
                .andExpect(jsonPath("$.page").value(1))
                .andExpect(jsonPath("$.totalElements").value(21));
    }

    @Test
    void 어드민이_사용자_role을_변경한다() throws Exception {
        mockMvc.perform(patch("/v1/admin/users/" + normalUserId + "/role")
                        .header(HttpHeaders.AUTHORIZATION, adminBearer)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"role\":\"ADMIN\"}"))
                .andExpect(status().isOk());

        assertThat(adminUserAccountRepository
                        .findActiveAccess(normalUserId)
                        .map(AdminUserAccountRepository.ActiveAccess::getRole))
                .contains(UserRole.ADMIN);
    }

    @Test
    void 가입한_사용자의_기본_role은_USER다() throws Exception {
        // 가입은 role을 넣지 않고 DB 기본값을 쓴다. 관리자 매핑이 그 값을 그대로 보여 준다.
        mockMvc.perform(get("/v1/admin/users/" + normalUserId).header(HttpHeaders.AUTHORIZATION, adminBearer))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.role").value("USER"));
    }

    @Test
    void 존재하지_않는_사용자_role_변경시_404를_반환한다() throws Exception {
        mockMvc.perform(patch("/v1/admin/users/999999999/role")
                        .header(HttpHeaders.AUTHORIZATION, adminBearer)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"role\":\"ADMIN\"}"))
                .andExpect(status().isNotFound());
    }

    @Test
    void 어드민이_자기_자신_role_변경시_422를_반환한다() throws Exception {
        mockMvc.perform(patch("/v1/admin/users/" + adminId + "/role")
                        .header(HttpHeaders.AUTHORIZATION, adminBearer)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"role\":\"USER\"}"))
                .andExpect(status().isUnprocessableContent());
    }

    @Test
    void 어드민이_사용자_알림설정을_변경한다() throws Exception {
        mockMvc.perform(patch("/v1/admin/users/" + normalUserId + "/notify-settings")
                        .header(HttpHeaders.AUTHORIZATION, adminBearer)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"notifyDue\":false,\"notifyOverdue\":false}"))
                .andExpect(status().isOk());

        Map<String, Object> updated = userRow(normalUserId);
        assertThat(updated)
                .containsEntry("notify_due", false)
                .containsEntry("notify_overdue", false)
                .containsEntry("notify_contract_expiry", true)
                // 임대인 푸시 설정 변경이 세입자 알림톡 토글까지 건드리면 안 된다.
                .containsEntry("alimtalk_enabled", true);
        assertThat(updated.get("updated_at")).isNotEqualTo(Timestamp.valueOf(SEEDED_AT));
        assertThat(updated.get("deleted_at")).isNull();

        mockMvc.perform(patch("/v1/admin/users/" + normalUserId + "/notify-settings")
                        .header(HttpHeaders.AUTHORIZATION, adminBearer)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"notifyOverdue\":true}"))
                .andExpect(status().isOk());

        assertThat(userRow(normalUserId)).containsEntry("notify_due", false).containsEntry("notify_overdue", true);
    }

    @Test
    void 바뀌는_값이_없는_알림설정_변경은_행을_갱신하지_않는다() throws Exception {
        mockMvc.perform(patch("/v1/admin/users/" + normalUserId + "/notify-settings")
                        .header(HttpHeaders.AUTHORIZATION, adminBearer)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isOk());
        mockMvc.perform(patch("/v1/admin/users/" + normalUserId + "/notify-settings")
                        .header(HttpHeaders.AUTHORIZATION, adminBearer)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"notifyDue\":true,\"notifyOverdue\":true,\"notifyContractExpiry\":true}"))
                .andExpect(status().isOk());

        assertThat(userRow(normalUserId)).containsEntry("updated_at", Timestamp.valueOf(SEEDED_AT));
    }

    @Test
    void 알림설정_본문이_없으면_400_사용자가_없으면_404를_반환한다() throws Exception {
        mockMvc.perform(patch("/v1/admin/users/" + normalUserId + "/notify-settings")
                        .header(HttpHeaders.AUTHORIZATION, adminBearer)
                        .contentType(MediaType.APPLICATION_JSON))
                .andExpect(status().isBadRequest());
        mockMvc.perform(patch("/v1/admin/users/999999999/notify-settings")
                        .header(HttpHeaders.AUTHORIZATION, adminBearer)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"notifyDue\":false}"))
                .andExpect(status().isNotFound());
    }

    @Test
    void 어드민이_유저의_알림톡_설정을_끄고_다시_켠다() throws Exception {
        // 가입 기본값은 켜짐이다. 실제 발송은 임차인별 설정(기본 꺼짐)이 결정한다.
        assertThat(userRow(normalUserId)).containsEntry("alimtalk_enabled", true);

        mockMvc.perform(patch("/v1/admin/users/" + normalUserId + "/alimtalk")
                        .header(HttpHeaders.AUTHORIZATION, adminBearer)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"alimtalkEnabled\":false}"))
                .andExpect(status().isOk());
        assertThat(userRow(normalUserId))
                .containsEntry("alimtalk_enabled", false)
                .containsEntry("notify_due", true);

        mockMvc.perform(patch("/v1/admin/users/" + normalUserId + "/alimtalk")
                        .header(HttpHeaders.AUTHORIZATION, adminBearer)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"alimtalkEnabled\":true}"))
                .andExpect(status().isOk());
        assertThat(userRow(normalUserId)).containsEntry("alimtalk_enabled", true);
    }

    @Test
    void 알림톡_차단_요청에_값이_없으면_400을_반환한다() throws Exception {
        mockMvc.perform(patch("/v1/admin/users/" + normalUserId + "/alimtalk")
                        .header(HttpHeaders.AUTHORIZATION, adminBearer)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void 어드민이_자기_자신_삭제시_422를_반환한다() throws Exception {
        mockMvc.perform(delete("/v1/admin/users/" + adminId).header(HttpHeaders.AUTHORIZATION, adminBearer))
                .andExpect(status().isUnprocessableContent());
    }

    @Test
    void 이미_삭제된_사용자_삭제시_404를_반환한다() throws Exception {
        jdbcTemplate.update("UPDATE users SET deleted_at = ? WHERE user_id = ?", SEEDED_AT, normalUserId);

        mockMvc.perform(delete("/v1/admin/users/" + normalUserId).header(HttpHeaders.AUTHORIZATION, adminBearer))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.type").value("/problems/user-not-found"));
    }

    @Test
    void 어드민이_일반_유저의_임퍼소네이션_토큰을_발급받는다() throws Exception {
        MvcResult result = mockMvc.perform(post("/v1/admin/users/" + normalUserId + "/impersonation-tokens")
                        .header(HttpHeaders.AUTHORIZATION, adminBearer))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.accessToken").isString())
                .andExpect(jsonPath("$.refreshToken").isString())
                .andReturn();

        String body = result.getResponse().getContentAsString(StandardCharsets.UTF_8);
        String accessToken = JsonPath.read(body, "$.accessToken");
        String refreshToken = JsonPath.read(body, "$.refreshToken");
        assertThat(JsonPath.<Map<String, Object>>read(body, "$")).containsOnlyKeys("accessToken", "refreshToken");
        Claims access = claims(accessToken);
        Claims refresh = claims(refreshToken);
        assertThat(access.getSubject()).isEqualTo(normalUserId.toString());
        assertThat(access.get("type", String.class)).isEqualTo("ACCESS");
        assertThat(refresh.getSubject()).isEqualTo(normalUserId.toString());
        assertThat(refresh.get("type", String.class)).isEqualTo("REFRESH");
        verify(refreshTokenRepository)
                .upsertActiveToken(
                        normalUserId,
                        refreshToken,
                        LocalDateTime.ofInstant(refresh.getExpiration().toInstant(), ZoneId.of("Asia/Seoul")));
        // 대리 로그인은 사용자의 실제 로그인이 아니므로 로그인 이벤트 등 업무 이벤트를 남기지 않는다.
        assertThat(applicationEvents.stream(Object.class).filter(event -> !(event instanceof ApplicationEvent)))
                .isEmpty();
    }

    @Test
    void 다른_어드민_대상_임퍼소네이션은_422를_반환한다() throws Exception {
        Long otherAdminId = insertUser(UUID.randomUUID() + "@example.com", null, "GOOGLE", "VERIFIED");
        AdminAccountFixture.grantAdmin(adminUserAccountRepository, otherAdminId);

        mockMvc.perform(post("/v1/admin/users/" + otherAdminId + "/impersonation-tokens")
                        .header(HttpHeaders.AUTHORIZATION, adminBearer))
                .andExpect(status().isUnprocessableContent());

        verify(refreshTokenRepository, never()).upsertActiveToken(anyLong(), anyString(), any());
    }

    @Test
    void 존재하지_않는_유저_임퍼소네이션은_404를_반환한다() throws Exception {
        mockMvc.perform(post("/v1/admin/users/999999999/impersonation-tokens")
                        .header(HttpHeaders.AUTHORIZATION, adminBearer))
                .andExpect(status().isNotFound());

        verify(refreshTokenRepository, never()).upsertActiveToken(eq(999999999L), anyString(), any());
    }

    private Long insertUser(String email, String phone, String provider, String userStatus) {
        jdbcTemplate.update("""
                INSERT INTO users (phone, provider, email, user_status, notify_due, alimtalk_enabled, notify_overdue,
                                   notify_contract_expiry, created_at, updated_at)
                VALUES (?, ?, ?, ?, TRUE, TRUE, TRUE, TRUE, ?, ?)
                """, phone, provider, email, userStatus, SEEDED_AT, SEEDED_AT);
        return jdbcTemplate.queryForObject("SELECT user_id FROM users WHERE email = ?", Long.class, email);
    }

    private Long insertFcmToken(Long userId, String value, String platform) {
        jdbcTemplate.update("""
                INSERT INTO fcm_tokens (user_id, value, platform, silent_wakeup_subscribed, created_at, updated_at)
                VALUES (?, ?, ?, FALSE, ?, ?)
                """, userId, value, platform, SEEDED_AT, SEEDED_AT);
        return jdbcTemplate.queryForObject("SELECT fcm_token_id FROM fcm_tokens WHERE value = ?", Long.class, value);
    }

    private Long insertRoom(Long userId, Long propertyId, String name) {
        String marker = UUID.randomUUID().toString();
        jdbcTemplate.update("""
                INSERT INTO rooms (user_id, property_id, name, created_at, updated_at) VALUES (?, ?, ?, ?, ?)
                """, userId, propertyId, name == null ? marker : name, SEEDED_AT, SEEDED_AT);
        Long roomId = jdbcTemplate.queryForObject(
                "SELECT room_id FROM rooms WHERE property_id = ? AND name = ?",
                Long.class,
                propertyId,
                name == null ? marker : name);
        if (name == null) {
            // 무기명 주차 호실은 이름 없이 저장된다.
            jdbcTemplate.update("UPDATE rooms SET name = NULL WHERE room_id = ?", roomId);
        }
        return roomId;
    }

    private void insertTenant(Long userId, Long propertyId, Long roomId, String contractType, String endDate) {
        boolean parking = "PARKING".equals(contractType);
        jdbcTemplate.update(
                """
                INSERT INTO tenants (user_id, property_id, room_id, contract_type, parking_enabled, vehicle_number, name,
                                     phone, rent_price, maintenance_fee, deposit_amount, payment_day, billing_timing,
                                     rent_billing_cycle, start_date, end_date, notify_enabled, due_alimtalk_enabled,
                                     created_at, updated_at)
                VALUES (?, ?, ?, ?, ?, ?, '홍길동', '01012345678', 500000, 0, 10000000, 5, 'PREPAID', 'MONTHLY',
                        DATE '2026-01-01', ?, TRUE, FALSE, ?, ?)
                """,
                userId,
                propertyId,
                roomId,
                contractType,
                parking,
                parking ? "12가3456" : null,
                endDate == null ? null : LocalDate.parse(endDate),
                SEEDED_AT,
                SEEDED_AT);
    }

    /** 변경 감지로 쓰는 사용자 행을 커밋 전에 DB에 반영한 뒤 읽는다. */
    private Map<String, Object> userRow(Long userId) {
        entityManager.flush();
        return jdbcTemplate.queryForMap("""
                SELECT notify_due, notify_overdue, notify_contract_expiry, alimtalk_enabled, updated_at, deleted_at
                FROM users WHERE user_id = ?
                """, userId);
    }

    private Claims claims(String token) {
        return Jwts.parser()
                .verifyWith(Keys.hmacShaKeyFor(jwtKey.getBytes(StandardCharsets.UTF_8)))
                .clock(() -> new Date())
                .build()
                .parseSignedClaims(token)
                .getPayload();
    }
}
