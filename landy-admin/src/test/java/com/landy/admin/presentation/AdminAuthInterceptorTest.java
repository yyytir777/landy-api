package com.landy.admin.presentation;

import static org.hamcrest.Matchers.endsWith;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.options;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.jdbc.support.KeyHolder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.context.WebApplicationContext;

import com.landy.admin.AdminApplication;
import com.landy.admin.fixture.AdminFirebaseTestConfiguration;
import com.landy.admin.global.auth.AdminJwtCodec;

/**
 * 관리자 API 인증·인가가 사용자 API 인증 뒤 관리자 인가가 돌던 때와 같은 순서·응답을 내는지 실제 MVC 체인으로 확인한다.
 *
 * <p>순서: 토큰 형식(DB 전) → 토큰 검증 → 삭제되지 않은 사용자 → 전화번호 인증 → 역할. 토큰은 사용자 API와 같은 키·형식으로
 * 발급하고 사용자 행은 사용자 경로가 만든 것과 같은 모양으로 SQL로 넣는다.
 */
@SpringBootTest(classes = AdminApplication.class)
@Import(AdminFirebaseTestConfiguration.class)
@Transactional
class AdminAuthInterceptorTest {

    private static final LocalDateTime SEEDED_AT = LocalDateTime.of(2026, 1, 1, 9, 0);

    @Autowired
    private WebApplicationContext context;

    @Autowired
    private JdbcClient jdbc;

    @Autowired
    private AdminJwtCodec adminJwtCodec;

    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.webAppContextSetup(context).build();
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "/v1/admin/users",
                "/v1/admin/batch/jobs",
                "/v1/admin/maintenance-quotes/1/corrections",
                "/v1/admin/dashboard/signups"
            })
    void 토큰_없으면_401(String path) throws Exception {
        mockMvc.perform(get(path))
                .andExpect(status().isUnauthorized())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.type").value("/problems/access-token-missing"))
                .andExpect(jsonPath("$.title").value("Unauthorized"))
                .andExpect(jsonPath("$.detail").value("Access 토큰이 필요합니다."))
                .andExpect(jsonPath("$.instance").value(path));
    }

    @ParameterizedTest
    @ValueSource(strings = {"bearer token", "Token abc", "Bearer", "", "Basic YWRtaW46YWRtaW4="})
    void Bearer_형식이_아니면_토큰_검증_전에_401(String authorization) throws Exception {
        mockMvc.perform(get("/v1/admin/users").header(HttpHeaders.AUTHORIZATION, authorization))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.type").value("/problems/access-token-missing"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"Bearer not-a-jwt", "Bearer ", "Bearer a.b.c"})
    void 서명_형식이_잘못된_토큰은_401_invalid(String authorization) throws Exception {
        mockMvc.perform(get("/v1/admin/users").header(HttpHeaders.AUTHORIZATION, authorization))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.type").value("/problems/access-token-invalid"))
                .andExpect(jsonPath("$.detail").value("유효하지 않은 Access 토큰입니다."));
    }

    @Test
    void refresh_토큰으로는_관리자_API를_호출할_수_없다() throws Exception {
        long admin = admin();
        String refreshToken = adminJwtCodec.issue(admin).refreshToken();

        mockMvc.perform(get("/v1/admin/users").header(HttpHeaders.AUTHORIZATION, "Bearer " + refreshToken))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.type").value("/problems/access-token-invalid"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"/v1/admin/users", "/v1/admin/dashboard/signups"})
    void 삭제됐거나_없는_사용자는_404(String path) throws Exception {
        long removed = user("VERIFIED", "ADMIN");
        jdbc.sql("UPDATE users SET deleted_at = :now WHERE user_id = :userId")
                .param("now", SEEDED_AT)
                .param("userId", removed)
                .update();

        mockMvc.perform(get(path).header(HttpHeaders.AUTHORIZATION, bearerFor(removed)))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.type").value("/problems/user-not-found"))
                .andExpect(jsonPath("$.detail").value("유저를 찾을 수 없습니다."));
        mockMvc.perform(get(path).header(HttpHeaders.AUTHORIZATION, bearerFor(Long.MAX_VALUE)))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.type").value("/problems/user-not-found"));
    }

    @ParameterizedTest
    @CsvSource({
        "/v1/admin/users,USER",
        "/v1/admin/users,ADMIN",
        "/v1/admin/dashboard/signups,USER",
        "/v1/admin/dashboard/signups,ADMIN"
    })
    void 전화번호_인증_전_사용자는_역할과_무관하게_403_phone_verification(String path, String role) throws Exception {
        long draft = user("DRAFT", role);

        mockMvc.perform(get(path).header(HttpHeaders.AUTHORIZATION, bearerFor(draft)))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.type").value("/problems/phone-verification-required"))
                .andExpect(jsonPath("$.detail").value("전화번호 인증이 필요합니다."));
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "/v1/admin/users",
                "/v1/admin/batch/jobs",
                "/v1/admin/release-policies",
                "/v1/admin/notifications",
                "/v1/admin/tenants",
                "/v1/admin/alimtalks",
                "/v1/admin/dashboard/signups",
                "/v1/admin/maintenance-quotes/1/corrections"
            })
    void 일반_유저_토큰이면_403(String path) throws Exception {
        mockMvc.perform(get(path).header(HttpHeaders.AUTHORIZATION, bearerFor(user("ONBOARDED", "USER"))))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.type").value("/problems/admin-forbidden"))
                .andExpect(jsonPath("$.detail").value("관리자 권한이 필요합니다."));
    }

    @Test
    void 일반_유저_토큰이면_변경_요청도_403() throws Exception {
        // 대상 ID는 없어도 된다. 인가가 preHandle에서 끝나 handler·본문 변환까지 가지 않는다.
        String bearer = bearerFor(user("VERIFIED", "USER"));
        mockMvc.perform(delete("/v1/admin/fcm-tokens/1").header(HttpHeaders.AUTHORIZATION, bearer))
                .andExpect(status().isForbidden());
        mockMvc.perform(patch("/v1/admin/users/1/role")
                        .header(HttpHeaders.AUTHORIZATION, bearer)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"role\":\"ADMIN\"}"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.type").value("/problems/admin-forbidden"));
        mockMvc.perform(put("/v1/admin/maintenance-quotes/1/delivery")
                        .header(HttpHeaders.AUTHORIZATION, bearer)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.type").value("/problems/admin-forbidden"));
    }

    @Test
    void 가입자_통계는_관리자_인증부터_실제_집계와_응답까지_연결된다() throws Exception {
        long administrator = admin();
        long draft = user("DRAFT", "USER");
        long withdrawn = user("ONBOARDED", "USER");
        long outside = user("VERIFIED", "USER");
        jdbc.sql("UPDATE users SET created_at = :createdAt WHERE user_id IN (:ids)")
                .param("createdAt", LocalDateTime.of(2025, 4, 15, 0, 0))
                .param("ids", List.of(administrator, draft))
                .update();
        jdbc.sql("UPDATE users SET created_at = :createdAt, deleted_at = :deletedAt WHERE user_id = :id")
                .param("createdAt", LocalDateTime.of(2025, 4, 17, 12, 0))
                .param("deletedAt", SEEDED_AT)
                .param("id", withdrawn)
                .update();
        jdbc.sql("UPDATE users SET created_at = :createdAt WHERE user_id = :id")
                .param("createdAt", LocalDateTime.of(2025, 4, 22, 0, 0))
                .param("id", outside)
                .update();

        mockMvc.perform(get("/v1/admin/dashboard/signups")
                        .header(HttpHeaders.AUTHORIZATION, bearerFor(administrator))
                        .param("startDate", "2025-04-15")
                        .param("endDate", "2025-04-21"))
                .andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(jsonPath("$.startDate").value("2025-04-15"))
                .andExpect(jsonPath("$.endDate").value("2025-04-21"))
                .andExpect(jsonPath("$.timezone").value("Asia/Seoul"))
                .andExpect(jsonPath("$.totalCount").value(3))
                .andExpect(jsonPath("$.dailyCounts.length()").value(7))
                .andExpect(jsonPath("$.dailyCounts[0].date").value("2025-04-15"))
                .andExpect(jsonPath("$.dailyCounts[0].count").value(2))
                .andExpect(jsonPath("$.dailyCounts[2].count").value(1))
                .andExpect(jsonPath("$.dailyCounts[6].date").value("2025-04-21"))
                .andExpect(jsonPath("$.dailyCounts[6].count").value(0))
                .andExpect(jsonPath("$.generatedAt").value(endsWith("+09:00")));
    }

    @Test
    void 권한_회수는_다음_요청부터_즉시_반영된다() throws Exception {
        long admin = admin();
        String bearer = bearerFor(admin);
        mockMvc.perform(get("/v1/admin/users").header(HttpHeaders.AUTHORIZATION, bearer))
                .andExpect(status().isOk());

        jdbc.sql("UPDATE users SET role = 'USER' WHERE user_id = :userId")
                .param("userId", admin)
                .update();

        mockMvc.perform(get("/v1/admin/users").header(HttpHeaders.AUTHORIZATION, bearer))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.type").value("/problems/admin-forbidden"));
    }

    @Test
    void preflight는_인증하지_않는다() throws Exception {
        mockMvc.perform(options("/v1/admin/users")).andExpect(status().isOk());
    }

    @Test
    void 존재하는_경로의_다른_메서드는_인증_없이_405() throws Exception {
        mockMvc.perform(put("/v1/admin/users"))
                .andExpect(status().isMethodNotAllowed())
                .andExpect(jsonPath("$.type").value("/problems/method-not-allowed"))
                .andExpect(jsonPath("$.detail").value("지원하지 않는 HTTP 메서드입니다"));
    }

    @Test
    void 없는_관리자_경로는_토큰이_없어도_404() throws Exception {
        mockMvc.perform(get("/v1/admin/no-such-endpoint"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.type").value("/problems/not-found"))
                .andExpect(jsonPath("$.detail").value("요청한 리소스를 찾을 수 없습니다"));
    }

    // 삭제된 관리자 주소는 관리자 토큰이어도 인가 대신 MVC 404로 끝난다 (정적 리소스 handler 분기)
    @ParameterizedTest
    @CsvSource({
        "/v1/admin/batch/executions/21/retry, {\"confirmStale\":true}",
        "/v1/admin/batch/jobs/dailyNotificationJob/runs, {\"targetDate\":\"2026-09-30\"}"
    })
    void 삭제된_관리자_경로는_관리자_토큰이어도_404(String path, String body) throws Exception {
        mockMvc.perform(post(path)
                        .header(HttpHeaders.AUTHORIZATION, bearerFor(admin()))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.type").value("/problems/not-found"));
    }

    private String bearerFor(long userId) {
        return "Bearer " + adminJwtCodec.issue(userId).accessToken();
    }

    private long admin() {
        return user("VERIFIED", "ADMIN");
    }

    /** 사용자 경로가 만든 것과 같은 모양의 사용자 행이다. */
    private long user(String status, String role) {
        KeyHolder keyHolder = new GeneratedKeyHolder();
        jdbc.sql("""
                        INSERT INTO users (provider, email, user_status, notify_due, notify_overdue,
                                           notify_contract_expiry, role, created_at, updated_at)
                        VALUES ('KAKAO', :email, :status, true, true, true, :role, :now, :now)
                        """)
                .params(Map.of(
                        "email", UUID.randomUUID() + "@example.com", "status", status, "role", role, "now", SEEDED_AT))
                .update(keyHolder, "user_id");
        return keyHolder.getKeyAs(Long.class);
    }
}
