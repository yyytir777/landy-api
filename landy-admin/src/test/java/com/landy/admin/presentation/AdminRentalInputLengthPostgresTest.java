package com.landy.admin.presentation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.List;

import org.junit.jupiter.api.AfterEach;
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
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.context.WebApplicationContext;
import org.testcontainers.junit.jupiter.Testcontainers;

import com.landy.admin.AdminApplication;
import com.landy.admin.fixture.AdminFirebaseTestConfiguration;
import com.landy.admin.fixture.AdminRentalFixture;
import com.landy.admin.fixture.AdminRentalFixture.TenantRow;
import com.landy.admin.fixture.AdminSharedPostgres;
import com.landy.admin.global.auth.AdminJwtCodec;

/** 건물·임차인의 문자열 저장 경계를 실제 커밋과 HTTP 오류로 확인하며 같은 임대 스키마와 실행 준비를 재사용한다. */
@Testcontainers(disabledWithoutDocker = true)
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@SpringBootTest(
        classes = AdminApplication.class,
        properties = {"spring.flyway.enabled=true", "spring.jpa.hibernate.ddl-auto=validate"})
@Import(AdminFirebaseTestConfiguration.class)
class AdminRentalInputLengthPostgresTest {

    static final AdminSharedPostgres.Database POSTGRES = AdminSharedPostgres.newDatabase();

    @Autowired
    private WebApplicationContext context;

    @Autowired
    private JdbcClient jdbcClient;

    @Autowired
    private AdminJwtCodec adminJwtCodec;

    @Autowired
    private TransactionTemplate transaction;

    private AdminRentalFixture fixture;
    private MockMvc mockMvc;
    private String adminBearer;
    private long adminId;
    private long propertyId;

    @DynamicPropertySource
    static void postgres(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
        registry.add("spring.datasource.driver-class-name", () -> "org.postgresql.Driver");
    }

    @BeforeEach
    void setUp() {
        // 테스트 트랜잭션으로 감싸지 않아 서비스의 실제 커밋 실패도 HTTP 오류 처리기를 거친다.
        mockMvc = MockMvcBuilders.webAppContextSetup(context).build();
        fixture = new AdminRentalFixture(jdbcClient);
        adminId = fixture.admin();
        adminBearer = "Bearer " + adminJwtCodec.issue(adminId).accessToken();
        propertyId = fixture.property(adminId, "건물", "주소");
    }

    @AfterEach
    void cleanRows() {
        transaction.executeWithoutResult(status -> {
            for (String table : List.of("tenants", "rooms", "properties", "users")) {
                jdbcClient.sql("DELETE FROM " + table).update();
            }
        });
    }

    @Test
    void explicitAddressDeletionIsCommittedWithoutChangingOwnership() throws Exception {
        long ownerId =
                ((Number) fixture.row("properties", "property_id", propertyId).get("user_id")).longValue();

        mockMvc.perform(patch("/v1/admin/properties/" + propertyId)
                        .header(HttpHeaders.AUTHORIZATION, adminBearer)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"주소 없는 건물\",\"clearAddress\":true}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.address").doesNotExist());

        assertThat(fixture.row("properties", "property_id", propertyId))
                .containsEntry("name", "주소 없는 건물")
                .containsEntry("address", null)
                .containsEntry("user_id", ownerId)
                .containsEntry("deleted_at", null);
    }

    @ParameterizedTest
    @ValueSource(strings = {"a", "😀"})
    void propertyNameAndAddressAtTheStorageLimitAreCommitted(String character) throws Exception {
        String name = character.repeat(255);
        String address = character.repeat(255);

        mockMvc.perform(patch("/v1/admin/properties/" + propertyId)
                        .header(HttpHeaders.AUTHORIZATION, adminBearer)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"" + name + "\",\"address\":\"" + address + "\"}"))
                .andExpect(status().isOk());

        assertThat(fixture.row("properties", "property_id", propertyId))
                .containsEntry("name", name)
                .containsEntry("address", address);
    }

    @ParameterizedTest
    @CsvSource({"name,a", "address,a", "name,😀", "address,😀"})
    void oversizedPropertyFieldIsRejectedBeforeChangingTheRow(String field, String character) throws Exception {
        String oversized = character.repeat(256);
        String name = "name".equals(field) ? oversized : "수정 건물";
        String address = "address".equals(field) ? oversized : "수정 주소";

        mockMvc.perform(patch("/v1/admin/properties/" + propertyId)
                        .header(HttpHeaders.AUTHORIZATION, adminBearer)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"" + name + "\",\"address\":\"" + address + "\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.type").value("/problems/request-body-invalid"));

        assertThat(fixture.row("properties", "property_id", propertyId))
                .containsEntry("name", "건물")
                .containsEntry("address", "주소");
    }

    @ParameterizedTest
    @ValueSource(strings = {"a", "😀"})
    void tenantNameAtTheStorageLimitIsCommitted(String character) throws Exception {
        long tenantId = createTenant();
        String name = character.repeat(255);

        mockMvc.perform(patch("/v1/admin/tenants/" + tenantId)
                        .header(HttpHeaders.AUTHORIZATION, adminBearer)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"" + name + "\"}"))
                .andExpect(status().isOk());

        assertThat(fixture.row("tenants", "tenant_id", tenantId)).containsEntry("name", name);
    }

    @ParameterizedTest
    @ValueSource(strings = {"a", "😀"})
    void oversizedTenantNameIsRejectedBeforeChangingTheRow(String character) throws Exception {
        long tenantId = createTenant();
        Object originalName = fixture.row("tenants", "tenant_id", tenantId).get("name");

        mockMvc.perform(patch("/v1/admin/tenants/" + tenantId)
                        .header(HttpHeaders.AUTHORIZATION, adminBearer)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"" + character.repeat(256) + "\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.type").value("/problems/request-body-invalid"));

        assertThat(fixture.row("tenants", "tenant_id", tenantId)).containsEntry("name", originalName);
    }

    private long createTenant() {
        long roomId = fixture.room(adminId, propertyId, "101");
        return fixture.tenant(new TenantRow(adminId, propertyId, roomId));
    }
}
