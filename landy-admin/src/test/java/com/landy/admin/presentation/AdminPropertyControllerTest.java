package com.landy.admin.presentation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.anyString;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Map;

import jakarta.persistence.EntityManager;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.InOrder;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.setup.DefaultMockMvcBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.context.WebApplicationContext;

import com.landy.admin.AdminApplication;
import com.landy.admin.domain.vo.AdminGeocodingResult;
import com.landy.admin.fixture.AdminFirebaseTestConfiguration;
import com.landy.admin.fixture.AdminRentalFixture;
import com.landy.admin.fixture.AdminRentalFixture.TenantRow;
import com.landy.admin.fixture.PerRequestPersistenceContextFilter;
import com.landy.admin.global.auth.AdminJwtCodec;
import com.landy.admin.implementation.AdminPropertyCoordinateWriter;
import com.landy.admin.infra.geocoding.AdminNaverGeocodingClient;

/** 관리자 건물 조회·수정·삭제 HTTP 계약과 삭제 캐스케이드가 DB에 남기는 행을 확인한다. */
@SpringBootTest(
        classes = AdminApplication.class,
        properties = "landy.admin.property-geocoding.minimum-request-interval=0ms")
@Import(AdminFirebaseTestConfiguration.class)
@Transactional
class AdminPropertyControllerTest {

    private static final ZoneId SEOUL = ZoneId.of("Asia/Seoul");

    @Autowired
    private WebApplicationContext webApplicationContext;

    @Autowired
    private EntityManager entityManager;

    @Autowired
    private JdbcClient jdbcClient;

    @Autowired
    private AdminJwtCodec adminJwtCodec;

    @Autowired
    private AdminPropertyCoordinateWriter adminPropertyCoordinateWriter;

    @MockitoBean
    private AdminNaverGeocodingClient adminNaverGeocodingClient;

    @Autowired
    private PlatformTransactionManager platformTransactionManager;

    private Long adminId;
    private boolean cleanupCommittedFixtures;
    private AdminRentalFixture fixture;
    private MockMvc mockMvc;
    private String adminBearer;
    private Long ownerId;
    private Long propertyId;

    @BeforeEach
    void setUp() {
        DefaultMockMvcBuilder builder = MockMvcBuilders.webAppContextSetup(webApplicationContext);
        if (TransactionSynchronizationManager.isActualTransactionActive()) {
            builder.addFilters(new PerRequestPersistenceContextFilter(entityManager));
        }
        mockMvc = builder.build();
        fixture = new AdminRentalFixture(jdbcClient);

        adminId = fixture.admin();
        adminBearer = "Bearer " + adminJwtCodec.issue(adminId).accessToken();
        ownerId = fixture.user();
        propertyId = fixture.property(ownerId, "역삼동 원룸", "서울 강남구 테헤란로 1");
    }

    @Test
    void 어드민이_전체_건물_목록을_조회한다() throws Exception {
        mockMvc.perform(get("/v1/admin/properties").header(HttpHeaders.AUTHORIZATION, adminBearer))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.properties").isArray())
                .andExpect(jsonPath("$.properties[0].propertyId").value(propertyId))
                .andExpect(jsonPath("$.properties[0].userId").value(ownerId))
                .andExpect(jsonPath("$.properties[0].userEmail")
                        .value(fixture.row("users", "user_id", ownerId).get("email")))
                .andExpect(jsonPath("$.properties[0].name").value("역삼동 원룸"))
                .andExpect(jsonPath("$.properties[0].address").value("서울 강남구 테헤란로 1"))
                .andExpect(jsonPath("$.properties[0].activeTenantCount").value(0))
                .andExpect(jsonPath("$.properties[0].createdAt").value("2026-01-01T09:00:00"))
                .andExpect(jsonPath("$.page").value(0))
                .andExpect(jsonPath("$.size").value(20));
    }

    @Test
    void 건물_목록의_임차인_수는_삭제되지_않은_계약만_센다() throws Exception {
        saveTenant(propertyId, "101");
        long removedRoom = fixture.room(ownerId, propertyId, "102");
        fixture.tenant(new TenantRow(ownerId, propertyId, removedRoom).deletedAt(java.time.LocalDateTime.now()));

        mockMvc.perform(get("/v1/admin/properties")
                        .param("userId", String.valueOf(ownerId))
                        .header(HttpHeaders.AUTHORIZATION, adminBearer))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.properties[0].activeTenantCount").value(1));
    }

    @Test
    void 어드민이_사용자의_건물_목록을_조회한다() throws Exception {
        mockMvc.perform(get("/v1/admin/users/" + ownerId + "/properties")
                        .header(HttpHeaders.AUTHORIZATION, adminBearer))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.properties.length()").value(1))
                .andExpect(jsonPath("$.properties[0].propertyId").value(propertyId))
                .andExpect(jsonPath("$.properties[0].name").value("역삼동 원룸"))
                .andExpect(jsonPath("$.properties[0].activeTenantCount").value(0));
    }

    @Test
    void 존재하지_않는_사용자의_건물_목록은_404를_반환한다() throws Exception {
        mockMvc.perform(get("/v1/admin/users/999999999/properties").header(HttpHeaders.AUTHORIZATION, adminBearer))
                .andExpect(status().isNotFound());
    }

    @Test
    void 어드민이_건물의_임차인_목록을_조회한다() throws Exception {
        long tenant = saveTenant(propertyId, "101");

        mockMvc.perform(get("/v1/admin/properties/" + propertyId + "/tenants")
                        .header(HttpHeaders.AUTHORIZATION, adminBearer))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.tenants.length()").value(1))
                .andExpect(jsonPath("$.tenants[0].tenantId").value(tenant))
                .andExpect(jsonPath("$.tenants[0].roomNumber").value("101"))
                .andExpect(jsonPath("$.tenants[0].propertyId").value(propertyId));
    }

    @Test
    void 어드민이_건물_이름과_주소를_수정한다() throws Exception {
        seedCoordinates();
        mockMvc.perform(patch("/v1/admin/properties/" + propertyId)
                        .header(HttpHeaders.AUTHORIZATION, adminBearer)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"역삼동 투룸\",\"address\":\"서울 강남구 역삼로 2\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.propertyId").value(propertyId))
                .andExpect(jsonPath("$.userId").value(ownerId))
                .andExpect(jsonPath("$.name").value("역삼동 투룸"))
                .andExpect(jsonPath("$.address").value("서울 강남구 역삼로 2"));

        assertThat(propertyRow(propertyId))
                .containsEntry("name", "역삼동 투룸")
                .containsEntry("address", "서울 강남구 역삼로 2")
                .containsEntry("latitude", null)
                .containsEntry("longitude", null)
                .containsEntry("user_id", ownerId);
    }

    @Test
    void 주소를_생략하면_이름만_바꾸고_주소는_유지한다() throws Exception {
        seedCoordinates();
        mockMvc.perform(patch("/v1/admin/properties/" + propertyId)
                        .header(HttpHeaders.AUTHORIZATION, adminBearer)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"이름만\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.address").value("서울 강남구 테헤란로 1"));

        assertThat(propertyRow(propertyId)).containsEntry("latitude", 37.5).containsEntry("longitude", 127.0);

        long withoutAddress = fixture.property(ownerId, "주소없음", null);
        mockMvc.perform(patch("/v1/admin/properties/" + withoutAddress)
                        .header(HttpHeaders.AUTHORIZATION, adminBearer)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"여전히 주소없음\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.address").doesNotExist());
    }

    @Test
    void 같은_주소의_앞뒤_공백을_정리해도_좌표는_유지한다() throws Exception {
        seedCoordinates();
        mockMvc.perform(patch("/v1/admin/properties/" + propertyId)
                        .header(HttpHeaders.AUTHORIZATION, adminBearer)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"이름만\",\"address\":\"  서울 강남구 테헤란로 1  \"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.address").value("서울 강남구 테헤란로 1"));

        assertThat(propertyRow(propertyId)).containsEntry("latitude", 37.5).containsEntry("longitude", 127.0);
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "{\"name\":\"이름만\",\"address\":null}",
                "{\"name\":\"이름만\",\"address\":null,\"clearAddress\":false}",
                "{\"name\":\"이름만\",\"clearAddress\":false}",
                "{\"name\":\"이름만\",\"clearAddress\":null}"
            })
    void 주소_삭제를_명시하지_않으면_null과_미전달_주소는_유지한다(String body) throws Exception {
        mockMvc.perform(patch("/v1/admin/properties/" + propertyId)
                        .header(HttpHeaders.AUTHORIZATION, adminBearer)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.name").value("이름만"))
                .andExpect(jsonPath("$.address").value("서울 강남구 테헤란로 1"));

        assertThat(propertyRow(propertyId)).containsEntry("address", "서울 강남구 테헤란로 1");
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "{\"name\":\"주소 삭제\",\"clearAddress\":true}",
                "{\"name\":\"주소 삭제\",\"address\":null,\"clearAddress\":true}",
                "{\"name\":\"주소 삭제\",\"address\":\"   \"}"
            })
    void 주소_삭제를_명시하거나_빈_주소를_주면_주소와_좌표를_비운다(String body) throws Exception {
        seedCoordinates();
        mockMvc.perform(patch("/v1/admin/properties/" + propertyId)
                        .header(HttpHeaders.AUTHORIZATION, adminBearer)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.name").value("주소 삭제"))
                .andExpect(jsonPath("$.address").doesNotExist());

        assertThat(propertyRow(propertyId))
                .containsEntry("name", "주소 삭제")
                .containsEntry("address", null)
                .containsEntry("latitude", null)
                .containsEntry("longitude", null);
    }

    @Test
    void 좌표_저장은_현재_주소와_일치하는_빈_좌표만_채운다() {
        assertThat(adminPropertyCoordinateWriter.record(propertyId, "이전 주소", 37.5, 127))
                .isZero();
        assertThat(adminPropertyCoordinateWriter.record(propertyId, "서울 강남구 테헤란로 1", 37.5, 127))
                .isEqualTo(1);
        assertThat(adminPropertyCoordinateWriter.record(propertyId, "서울 강남구 테헤란로 1", 35.1, 129))
                .isZero();
        assertThat(propertyRow(propertyId))
                .containsEntry("name", "역삼동 원룸")
                .containsEntry("address", "서울 강남구 테헤란로 1")
                .containsEntry("latitude", 37.5)
                .containsEntry("longitude", 127.0);
    }

    @Test
    void 삭제되거나_좌표_한쪽만_있는_건물도_저장하지_않는다() {
        jdbcClient
                .sql("UPDATE properties SET deleted_at = CURRENT_TIMESTAMP WHERE property_id = ?")
                .param(propertyId)
                .update();
        assertThat(adminPropertyCoordinateWriter.record(propertyId, "서울 강남구 테헤란로 1", 37.5, 127))
                .isZero();
        jdbcClient
                .sql("UPDATE properties SET deleted_at = NULL, latitude = 37.1 WHERE property_id = ?")
                .param(propertyId)
                .update();
        assertThat(adminPropertyCoordinateWriter.record(propertyId, "서울 강남구 테헤란로 1", 37.5, 127))
                .isZero();
        jdbcClient
                .sql("UPDATE properties SET latitude = NULL, longitude = 127.1 WHERE property_id = ?")
                .param(propertyId)
                .update();
        assertThat(adminPropertyCoordinateWriter.record(propertyId, "서울 강남구 테헤란로 1", 37.5, 127))
                .isZero();
    }

    @Test
    void 본문_없이_25개_전체를_처리하고_첫_주소_실패_뒤에도_계속한다() throws Exception {
        for (int index = 2; index <= 25; index++) {
            fixture.property(ownerId, "건물" + index, "주소" + index);
        }
        when(adminNaverGeocodingClient.hasCredentials()).thenReturn(true);
        when(adminNaverGeocodingClient.locate(anyString())).thenReturn(AdminGeocodingResult.success(37.5, 127));
        when(adminNaverGeocodingClient.locate("서울 강남구 테헤란로 1")).thenReturn(AdminGeocodingResult.failed("EMPTY_RESULT"));
        mockMvc.perform(post("/v1/admin/properties/geocoding").header(HttpHeaders.AUTHORIZATION, adminBearer))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.targetCount").value(25))
                .andExpect(jsonPath("$.attemptedCount").value(25))
                .andExpect(jsonPath("$.updatedCount").value(24))
                .andExpect(jsonPath("$.skippedCount").value(0))
                .andExpect(jsonPath("$.failedCount").value(1))
                .andExpect(jsonPath("$.stopReason").value("EXHAUSTED"))
                .andExpect(jsonPath("$.failures[0].propertyId").value(propertyId))
                .andExpect(jsonPath("$.failures[0].reason").value("EMPTY_RESULT"))
                .andExpect(jsonPath("$.upToPropertyId").doesNotExist())
                .andExpect(jsonPath("$.nextAfterPropertyId").doesNotExist())
                .andExpect(jsonPath("$.hasMore").doesNotExist());
        verify(adminNaverGeocodingClient, times(25)).locate(anyString());
    }

    @Test
    void 본문_없는_좌표_조회에도_관리자_권한이_필요하다() throws Exception {
        mockMvc.perform(post("/v1/admin/properties/geocoding")).andExpect(status().isUnauthorized());
        String memberBearer = "Bearer " + adminJwtCodec.issue(ownerId).accessToken();
        mockMvc.perform(post("/v1/admin/properties/geocoding").header(HttpHeaders.AUTHORIZATION, memberBearer))
                .andExpect(status().isForbidden());
    }

    @Test
    void 후보가_있을때만_키를_요구하고_빈_본문과_빈_JSON을_허용한다() throws Exception {
        geocoding()
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.type").value("/problems/geocoding-unavailable"));
        seedCoordinates();
        geocoding()
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.targetCount").value(0))
                .andExpect(jsonPath("$.attemptedCount").value(0))
                .andExpect(jsonPath("$.stopReason").value("EXHAUSTED"))
                .andExpect(jsonPath("$.failures").isEmpty());
        mockMvc.perform(post("/v1/admin/properties/geocoding")
                        .header(HttpHeaders.AUTHORIZATION, adminBearer)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.targetCount").value(0));
        verify(adminNaverGeocodingClient, never()).locate(anyString());
    }

    @Test
    void 좌표_조회는_삭제와_빈주소와_기존좌표를_제외하고_ID순으로_처리한다() throws Exception {
        when(adminNaverGeocodingClient.hasCredentials()).thenReturn(true);
        when(adminNaverGeocodingClient.locate(anyString())).thenReturn(AdminGeocodingResult.success(37.5, 127));
        fixture.property(ownerId, "빈주소", "   ");
        fixture.property(ownerId, "주소없음", null);
        long deleted = fixture.property(ownerId, "삭제", "삭제 주소");
        jdbcClient
                .sql("UPDATE properties SET deleted_at = CURRENT_TIMESTAMP WHERE property_id = ?")
                .param(deleted)
                .update();
        long partial = fixture.property(ownerId, "한쪽좌표", "좌표 주소");
        jdbcClient
                .sql("UPDATE properties SET latitude = 37 WHERE property_id = ?")
                .param(partial)
                .update();
        long longitudeOnly = fixture.property(ownerId, "경도만", "경도 주소");
        jdbcClient
                .sql("UPDATE properties SET longitude = 127 WHERE property_id = ?")
                .param(longitudeOnly)
                .update();
        long complete = fixture.property(ownerId, "좌표있음", "완료 주소");
        jdbcClient
                .sql("UPDATE properties SET latitude = 37, longitude = 127 WHERE property_id = ?")
                .param(complete)
                .update();
        fixture.property(ownerId, "마지막", "마지막 주소");
        geocoding()
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.targetCount").value(2))
                .andExpect(jsonPath("$.attemptedCount").value(2))
                .andExpect(jsonPath("$.updatedCount").value(2))
                .andExpect(jsonPath("$.skippedCount").value(0))
                .andExpect(jsonPath("$.failedCount").value(0))
                .andExpect(jsonPath("$.stopReason").value("EXHAUSTED"));
        InOrder order = inOrder(adminNaverGeocodingClient);
        order.verify(adminNaverGeocodingClient).hasCredentials();
        order.verify(adminNaverGeocodingClient).locate("서울 강남구 테헤란로 1");
        order.verify(adminNaverGeocodingClient).locate("마지막 주소");
        verifyNoMoreInteractions(adminNaverGeocodingClient);
    }

    @Test
    void 후보_조회_후_추가된_건물은_다음_호출에서_처리한다() throws Exception {
        when(adminNaverGeocodingClient.hasCredentials()).thenReturn(true);
        when(adminNaverGeocodingClient.locate("서울 강남구 테헤란로 1")).thenAnswer(invocation -> {
            fixture.property(ownerId, "나중에 추가", "새 주소");
            return AdminGeocodingResult.success(37.5, 127);
        });
        geocoding()
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.targetCount").value(1))
                .andExpect(jsonPath("$.attemptedCount").value(1))
                .andExpect(jsonPath("$.updatedCount").value(1));
        verify(adminNaverGeocodingClient, never()).locate("새 주소");
        when(adminNaverGeocodingClient.locate("새 주소")).thenReturn(AdminGeocodingResult.success(35.1, 129));
        geocoding()
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.targetCount").value(1))
                .andExpect(jsonPath("$.attemptedCount").value(1))
                .andExpect(jsonPath("$.updatedCount").value(1));
        verify(adminNaverGeocodingClient).locate("새 주소");
    }

    @Test
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    void 좌표_조회는_트랜잭션_밖에서_호출하고_이후_실패해도_앞선_저장을_보존한다() throws Exception {
        cleanupCommittedFixtures = true;
        fixture.property(ownerId, "두번째", "두번째 주소");
        when(adminNaverGeocodingClient.hasCredentials()).thenReturn(true);
        when(adminNaverGeocodingClient.locate("서울 강남구 테헤란로 1")).thenAnswer(invocation -> {
            assertThat(TransactionSynchronizationManager.isActualTransactionActive())
                    .isFalse();
            return AdminGeocodingResult.success(37.5, 127);
        });
        when(adminNaverGeocodingClient.locate("두번째 주소")).thenAnswer(invocation -> {
            assertThat(TransactionSynchronizationManager.isActualTransactionActive())
                    .isFalse();
            new TransactionTemplate(platformTransactionManager)
                    .executeWithoutResult(status -> assertThat(propertyRow(propertyId))
                            .containsEntry("latitude", 37.5)
                            .containsEntry("longitude", 127.0));
            throw new IllegalStateException("later client failure");
        });
        geocoding().andExpect(status().isInternalServerError());
        assertThat(propertyRow(propertyId)).containsEntry("latitude", 37.5).containsEntry("longitude", 127.0);
        doReturn(AdminGeocodingResult.success(35.1, 129))
                .when(adminNaverGeocodingClient)
                .locate("두번째 주소");
        mockMvc.perform(post("/v1/admin/properties/geocoding")
                        .header(HttpHeaders.AUTHORIZATION, adminBearer)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.targetCount").value(1))
                .andExpect(jsonPath("$.attemptedCount").value(1))
                .andExpect(jsonPath("$.updatedCount").value(1));
        verify(adminNaverGeocodingClient, times(1)).locate("서울 강남구 테헤란로 1");
    }

    @AfterEach
    void cleanupNontransactionalFixtures() {
        if (cleanupCommittedFixtures) {
            jdbcClient
                    .sql("DELETE FROM properties WHERE user_id = ?")
                    .param(ownerId)
                    .update();
            jdbcClient
                    .sql("DELETE FROM users WHERE user_id IN (?, ?)")
                    .param(ownerId)
                    .param(adminId)
                    .update();
        }
    }

    private ResultActions geocoding() throws Exception {
        return mockMvc.perform(post("/v1/admin/properties/geocoding").header(HttpHeaders.AUTHORIZATION, adminBearer));
    }

    private void seedCoordinates() {
        jdbcClient
                .sql("UPDATE properties SET latitude = 37.5, longitude = 127.0 WHERE property_id = :id")
                .param("id", propertyId)
                .update();
    }

    @ParameterizedTest
    @ValueSource(strings = {"새 주소", ""})
    void 주소값과_주소_삭제를_동시에_요청하면_변경_없이_400을_반환한다(String address) throws Exception {
        mockMvc.perform(patch("/v1/admin/properties/" + propertyId)
                        .header(HttpHeaders.AUTHORIZATION, adminBearer)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"변경 이름\",\"address\":\"" + address + "\",\"clearAddress\":true}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.type").value("/problems/request-body-invalid"));

        assertThat(propertyRow(propertyId)).containsEntry("name", "역삼동 원룸").containsEntry("address", "서울 강남구 테헤란로 1");
    }

    @Test
    void 건물_이름이_공백이면_400을_반환한다() throws Exception {
        mockMvc.perform(patch("/v1/admin/properties/" + propertyId)
                        .header(HttpHeaders.AUTHORIZATION, adminBearer)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\" \"}"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void 임차인이_없는_건물은_다른_건물이_남아_있으면_삭제한다() throws Exception {
        saveAnotherProperty();

        mockMvc.perform(delete("/v1/admin/properties/" + propertyId).header(HttpHeaders.AUTHORIZATION, adminBearer))
                .andExpect(status().isNoContent());

        assertThat(propertyRow(propertyId).get("deleted_at")).isNotNull();
    }

    @Test
    void 임차인이_있는_건물은_삭제할_수_없다() throws Exception {
        saveAnotherProperty();
        saveTenant(propertyId, "101");

        mockMvc.perform(delete("/v1/admin/properties/" + propertyId).header(HttpHeaders.AUTHORIZATION, adminBearer))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.type").value("/problems/property-has-tenants"));

        assertThat(propertyRow(propertyId).get("deleted_at")).isNull();
    }

    @Test
    void 마지막_남은_건물은_삭제할_수_없다() throws Exception {
        mockMvc.perform(delete("/v1/admin/properties/" + propertyId).header(HttpHeaders.AUTHORIZATION, adminBearer))
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.type").value("/problems/property-last-undeletable"));

        assertThat(propertyRow(propertyId).get("deleted_at")).isNull();
    }

    @Test
    void 마지막_건물_판정이_임차인_판정보다_먼저다() throws Exception {
        saveTenant(propertyId, "101");

        mockMvc.perform(delete("/v1/admin/properties/" + propertyId).header(HttpHeaders.AUTHORIZATION, adminBearer))
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.type").value("/problems/property-last-undeletable"));
    }

    @Test
    void 존재하지_않는_건물은_404를_반환한다() throws Exception {
        mockMvc.perform(get("/v1/admin/properties/999999999/tenants").header(HttpHeaders.AUTHORIZATION, adminBearer))
                .andExpect(status().isNotFound());
    }

    @Test
    void 존재하지_않거나_삭제된_건물의_수정과_삭제는_404를_반환한다() throws Exception {
        saveAnotherProperty();
        mockMvc.perform(delete("/v1/admin/properties/" + propertyId).header(HttpHeaders.AUTHORIZATION, adminBearer))
                .andExpect(status().isNoContent());

        for (String path : new String[] {"/v1/admin/properties/999999999", "/v1/admin/properties/" + propertyId}) {
            mockMvc.perform(patch(path)
                            .header(HttpHeaders.AUTHORIZATION, adminBearer)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"name\":\"변경\"}"))
                    .andExpect(status().isNotFound())
                    .andExpect(jsonPath("$.type").value("/problems/property-not-found"));
            mockMvc.perform(delete(path).header(HttpHeaders.AUTHORIZATION, adminBearer))
                    .andExpect(status().isNotFound())
                    .andExpect(jsonPath("$.type").value("/problems/property-not-found"));
        }
    }

    private void saveAnotherProperty() {
        fixture.property(ownerId, "남은 건물", null);
    }

    private long saveTenant(Long targetPropertyId, String roomName) {
        long room = fixture.room(ownerId, targetPropertyId, roomName);
        return fixture.tenant(
                new TenantRow(ownerId, targetPropertyId, room).paymentDay(5).period(LocalDate.of(2026, 1, 1), null));
    }

    private Map<String, Object> propertyRow(long id) {
        return fixture.row("properties", "property_id", id);
    }
}
