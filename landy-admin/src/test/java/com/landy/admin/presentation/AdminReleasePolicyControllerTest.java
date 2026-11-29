package com.landy.admin.presentation;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.sql.Timestamp;
import java.time.LocalDateTime;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.context.WebApplicationContext;

import com.landy.admin.AdminApplication;
import com.landy.admin.fixture.AdminAccountFixture;
import com.landy.admin.fixture.AdminFirebaseTestConfiguration;
import com.landy.admin.fixture.AdminUserRows;
import com.landy.admin.global.auth.AdminJwtCodec;
import com.landy.admin.infra.persistence.AdminUserAccountRepository;

@SpringBootTest(classes = AdminApplication.class)
@Import(AdminFirebaseTestConfiguration.class)
@Transactional
class AdminReleasePolicyControllerTest {

    @Autowired
    private WebApplicationContext context;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private AdminUserAccountRepository adminUserAccountRepository;

    @Autowired
    private AdminJwtCodec adminJwtCodec;

    private MockMvc mockMvc;
    private String adminBearer;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.webAppContextSetup(context).build();

        long adminId = AdminUserRows.insertUser(jdbcTemplate, "GOOGLE", "VERIFIED");
        AdminAccountFixture.grantAdmin(adminUserAccountRepository, adminId);
        adminBearer = "Bearer " + adminJwtCodec.issue(adminId).accessToken();
    }

    @Test
    void 어드민이_릴리즈정책_목록을_조회한다() throws Exception {
        mockMvc.perform(get("/v1/admin/release-policies").header(HttpHeaders.AUTHORIZATION, adminBearer))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.releasePolicies").isArray())
                .andExpect(jsonPath("$.page").value(0))
                .andExpect(jsonPath("$.size").value(20));
    }

    @Test
    void platformAndChannelScopeAndRequestedSortApplyBeforeTheSecondPage() throws Exception {
        jdbcTemplate.update("DELETE FROM app_release_policies");
        long older = policy("ANDROID", "PRODUCTION", LocalDateTime.of(2026, 9, 1, 9, 0));
        long newer = policy("ANDROID", "DEVELOPMENT", LocalDateTime.of(2026, 10, 1, 9, 0));
        policy("IOS", "PRODUCTION", LocalDateTime.of(2026, 8, 1, 9, 0));
        mockMvc.perform(get("/v1/admin/release-policies")
                        .header(HttpHeaders.AUTHORIZATION, adminBearer)
                        .param("platform", "ANDROID")
                        .param("sort", "updatedAt,asc")
                        .param("page", "2")
                        .param("size", "1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(2))
                .andExpect(jsonPath("$.page").value(1))
                .andExpect(jsonPath("$.releasePolicies[0].appReleasePolicyId").value(newer));
        mockMvc.perform(get("/v1/admin/release-policies")
                        .header(HttpHeaders.AUTHORIZATION, adminBearer)
                        .param("platform", "ANDROID")
                        .param("channel", "PRODUCTION")
                        .param("sort", "appReleasePolicyId,asc"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(1))
                .andExpect(jsonPath("$.releasePolicies[0].appReleasePolicyId").value(older));
    }

    @Test
    void unsupportedSortReturnsTheQueryValidationProblem() throws Exception {
        mockMvc.perform(get("/v1/admin/release-policies")
                        .header(HttpHeaders.AUTHORIZATION, adminBearer)
                        .param("sort", "storeUrl,asc"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.type").value("/problems/query-param-invalid"));
    }

    private long policy(String platform, String channel, LocalDateTime date) {
        var key = new GeneratedKeyHolder();
        JdbcClient.create(jdbcTemplate)
                .sql("""
                INSERT INTO app_release_policies(platform, channel, latest_build_number, latest_version,
                    min_supported_build_number, store_url, force_update_title, force_update_message,
                    soft_update_title, soft_update_message, created_at, updated_at)
                VALUES (?, ?, 1, '1.0.0', 1, 'https://example.test/store', 'force', 'force body', 'soft', 'soft body', ?, ?)
                """)
                .params(platform, channel, Timestamp.valueOf(date), Timestamp.valueOf(date))
                .update(key, "app_release_policy_id");
        return key.getKey().longValue();
    }
}
