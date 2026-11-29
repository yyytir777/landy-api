package com.landy.admin.presentation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import jakarta.persistence.EntityManager;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.context.WebApplicationContext;

import com.landy.admin.AdminApplication;
import com.landy.admin.application.dto.AdminAlimtalkDispatch;
import com.landy.admin.application.dto.AdminAlimtalkSubmission;
import com.landy.admin.application.readmodel.AdminAlimtalkRemoteTemplate;
import com.landy.admin.domain.type.AdminAlimtalkStatus;
import com.landy.admin.domain.type.AdminAlimtalkTrigger;
import com.landy.admin.domain.type.AdminAlimtalkType;
import com.landy.admin.fixture.AdminAccountFixture;
import com.landy.admin.fixture.AdminFirebaseTestConfiguration;
import com.landy.admin.fixture.AdminNotifyRows;
import com.landy.admin.fixture.AdminUserRows;
import com.landy.admin.global.auth.AdminJwtCodec;
import com.landy.admin.infra.persistence.AdminAlimtalkOutboxRepository;
import com.landy.admin.infra.persistence.AdminUserAccountRepository;
import com.landy.admin.infra.solapi.AdminSolapiAlimtalkSender;
import com.landy.admin.infra.solapi.AdminSolapiTemplateClient;

/**
 * 알림톡 관리자 API의 HTTP 계약과 관리자 쓰기의 저장 결과를 확인한다. 발송 이력·시도 행은 사용자 경로·배치가 만드는 행이라
 * SQL로 직접 만든다. 관리자가 바꾼 템플릿·종결 상태를 사용자 경로가 그대로 읽는지는 core 데이터 계약 검증이 맡는다.
 */
@SpringBootTest(classes = AdminApplication.class)
@Import(AdminFirebaseTestConfiguration.class)
@Transactional
class AdminAlimtalkControllerTest {

    @Autowired
    private WebApplicationContext context;

    @Autowired
    private AdminUserAccountRepository adminUserAccountRepository;

    @Autowired
    private AdminAlimtalkOutboxRepository adminAlimtalkOutboxRepository;

    @Autowired
    private AdminJwtCodec adminJwtCodec;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private EntityManager entityManager;

    @MockitoBean
    private AdminSolapiAlimtalkSender adminSolapiAlimtalkSender;

    @MockitoBean
    private AdminSolapiTemplateClient adminSolapiTemplateClient;

    private MockMvc mockMvc;
    private String adminBearer;
    private Long ownerId;

    @Autowired
    private com.landy.admin.implementation.AdminAlimtalkSnapshotCodec snapshotCodec;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.webAppContextSetup(context).build();
        AdminNotifyRows.seedSendableTemplates(jdbcTemplate);
        given(adminSolapiAlimtalkSender.isConfigured()).willReturn(true);

        long adminUserId = AdminUserRows.insertUser(jdbcTemplate, "GOOGLE", "VERIFIED");
        AdminAccountFixture.grantAdmin(adminUserAccountRepository, adminUserId);
        adminBearer = "Bearer " + adminJwtCodec.issue(adminUserId).accessToken();

        ownerId = AdminUserRows.insertUser(jdbcTemplate, "KAKAO", "VERIFIED");

        AdminNotifyRows.insertAlimtalk(
                jdbcTemplate,
                ownerId,
                1L,
                AdminAlimtalkType.DUE,
                AdminAlimtalkTrigger.SCHEDULED,
                LocalDate.of(2026, 9, 1),
                LocalDate.of(2026, 9, 5),
                1_000_000L);
        AdminNotifyRows.insertAlimtalk(
                jdbcTemplate,
                ownerId,
                2L,
                AdminAlimtalkType.OVERDUE,
                AdminAlimtalkTrigger.MANUAL,
                LocalDate.of(2026, 6, 1),
                LocalDate.of(2026, 9, 18),
                500_000L);
        // 운영에서는 요청마다 영속성 컨텍스트가 새로 열린다. SQL로 만든 행을 관리자 매핑이 새로 읽게 한다.
        entityManager.flush();
        entityManager.clear();
    }

    @Test
    @DisplayName("발송 이력을 자동·수동으로 나눠 조회할 수 있다")
    void filtersHistoryByTrigger() throws Exception {
        mockMvc.perform(get("/v1/admin/alimtalks")
                        .param("triggerSource", "SCHEDULED")
                        .header(HttpHeaders.AUTHORIZATION, adminBearer))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.alimtalks.length()").value(1))
                .andExpect(jsonPath("$.alimtalks[0].triggerSource").value("SCHEDULED"))
                .andExpect(jsonPath("$.alimtalks[0].type").value("DUE"))
                .andExpect(jsonPath("$.alimtalks[0].billingMonth").value("2026-09"))
                .andExpect(jsonPath("$.alimtalks[0].status").value("READY"));

        mockMvc.perform(get("/v1/admin/alimtalks")
                        .param("triggerSource", "MANUAL")
                        .header(HttpHeaders.AUTHORIZATION, adminBearer))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.alimtalks.length()").value(1))
                .andExpect(jsonPath("$.alimtalks[0].type").value("OVERDUE"));
    }

    @Test
    @DisplayName("발송 이력에 없는 속성으로 정렬하면 처리되지 않은 예외(500)가 아니라 쿼리 오류(400)다")
    void unknownSortPropertyIsAQueryError() throws Exception {
        mockMvc.perform(get("/v1/admin/alimtalks").param("sort", "nope").header(HttpHeaders.AUTHORIZATION, adminBearer))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.type").value("/problems/query-param-invalid"));
        // 존재하는 속성 정렬은 그대로 쓸 수 있다.
        mockMvc.perform(get("/v1/admin/alimtalks")
                        .param("sort", "targetDate,desc")
                        .header(HttpHeaders.AUTHORIZATION, adminBearer))
                .andExpect(status().isOk());
    }

    @Test
    @DisplayName("임대인·세입자·기간으로도 좁힐 수 있고 조건을 생략하면 전체가 나온다")
    void filtersHistoryByOwnerTenantAndPeriod() throws Exception {
        mockMvc.perform(get("/v1/admin/alimtalks").header(HttpHeaders.AUTHORIZATION, adminBearer))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.alimtalks.length()").value(2))
                .andExpect(jsonPath("$.totalElements").value(2));

        mockMvc.perform(get("/v1/admin/alimtalks")
                        .param("userId", String.valueOf(ownerId))
                        .param("tenantId", "2")
                        .header(HttpHeaders.AUTHORIZATION, adminBearer))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.alimtalks.length()").value(1))
                .andExpect(jsonPath("$.alimtalks[0].recipientId").value(2));

        mockMvc.perform(get("/v1/admin/alimtalks")
                        .param("from", "2026-09-10")
                        .header(HttpHeaders.AUTHORIZATION, adminBearer))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.alimtalks.length()").value(1))
                .andExpect(jsonPath("$.alimtalks[0].targetDate").value("2026-09-18"));
    }

    @Test
    @DisplayName("이력에 수신자 개인정보를 담지 않는다")
    void historyCarriesNoRecipientPii() throws Exception {
        mockMvc.perform(get("/v1/admin/alimtalks").header(HttpHeaders.AUTHORIZATION, adminBearer))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.alimtalks[0].phone").doesNotExist())
                .andExpect(jsonPath("$.alimtalks[0].name").doesNotExist());
    }

    @Test
    @DisplayName("ID 변경은 승인 원본을 가져와 설정과 함께 저장하고 본문 roundtrip은 허용한다")
    void readsAndUpdatesTemplateKeepingOmittedValues() throws Exception {
        given(adminSolapiTemplateClient.findRemoteTemplate("due-new"))
                .willReturn(Optional.of(remote("pf-new", "due-new", "NONE", "새 승인 본문", null, null)));
        mockMvc.perform(patch("/v1/admin/alimtalks/templates/DUE")
                        .header(HttpHeaders.AUTHORIZATION, adminBearer)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"pfId\":\"pf-new\",\"templateId\":\"due-new\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.body").value("새 승인 본문"))
                .andExpect(jsonPath("$.form").value("NONE"))
                .andExpect(jsonPath("$.status").value("APPROVED"))
                .andExpect(jsonPath("$.syncRequired").value(false))
                .andExpect(jsonPath("$.syncedAt").exists());
        entityManager.flush();
        assertThat(templateRow("DUE"))
                .containsEntry("pf_id", "pf-new")
                .containsEntry("template_id", "due-new")
                .containsEntry("body", "새 승인 본문");
        mockMvc.perform(patch("/v1/admin/alimtalks/templates/DUE")
                        .header(HttpHeaders.AUTHORIZATION, adminBearer)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"body\":\"새 승인 본문\",\"enabled\":false}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.enabled").value(false));
        verify(adminSolapiTemplateClient).findRemoteTemplate("due-new");
    }

    @Test
    @DisplayName("본문 수동 수정은 거절하고 이전 승인 원본을 보존한다")
    void rejectsManualProviderBodyEdit() throws Exception {
        mockMvc.perform(patch("/v1/admin/alimtalks/templates/OVERDUE")
                        .header(HttpHeaders.AUTHORIZATION, adminBearer)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"body\":\"직접 바꾼 문구\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.detail").value("승인 본문은 직접 수정할 수 없습니다. 템플릿 동기화 API로 갱신해 주세요."));
        assertThat(templateRow("OVERDUE")).containsEntry("body", AdminNotifyRows.OVERDUE_BODY);
        verify(adminSolapiTemplateClient, never()).findRemoteTemplate(anyString());
    }

    @Test
    @DisplayName("설정을 끄면 발송할 수 없는 상태로 저장된다")
    void disablingTemplateStoresUnsendableState() throws Exception {
        mockMvc.perform(patch("/v1/admin/alimtalks/templates/{type}", "OVERDUE")
                        .header(HttpHeaders.AUTHORIZATION, adminBearer)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"enabled\": false}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.enabled").value(false))
                .andExpect(jsonPath("$.sendable").value(false))
                // 생략한 채널·템플릿·본문은 빈 값으로 바뀌지 않고 유지된다.
                .andExpect(jsonPath("$.pfId").value("pf-test"))
                .andExpect(jsonPath("$.templateId").value("overdue-template"))
                .andExpect(jsonPath("$.body").value(AdminNotifyRows.OVERDUE_BODY));

        entityManager.flush();
        assertThat(templateRow("OVERDUE"))
                .containsEntry("enabled", false)
                .containsEntry("pf_id", "pf-test")
                .containsEntry("body", AdminNotifyRows.OVERDUE_BODY);
    }

    @Test
    @DisplayName("동일 ID의 명시적 동기화는 강조형 메타데이터를 저장하고 조회에 반영한다")
    void readsRemoteTemplateAtRequestTime() throws Exception {
        given(adminSolapiTemplateClient.findRemoteTemplate("overdue-template"))
                .willReturn(Optional.of(remote("pf-test", "overdue-template", "TEXT", "#{납부액}원", "강조 제목", "보조 문구")));
        mockMvc.perform(post("/v1/admin/alimtalks/templates/OVERDUE/sync")
                        .header(HttpHeaders.AUTHORIZATION, adminBearer))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.form").value("TEXT"))
                .andExpect(jsonPath("$.content").value("#{납부액}원"))
                .andExpect(jsonPath("$.title").value("강조 제목"))
                .andExpect(jsonPath("$.subtitle").value("보조 문구"))
                .andExpect(jsonPath("$.sendable").value(true));
        mockMvc.perform(get("/v1/admin/alimtalks/templates/OVERDUE/remote")
                        .header(HttpHeaders.AUTHORIZATION, adminBearer))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.storedBodyMatches").value(true))
                .andExpect(jsonPath("$.storedTitleMatches").value(true))
                .andExpect(jsonPath("$.emphasizeType").value("TEXT"));
    }

    @Test
    @DisplayName("가져오기 실패와 미지원 형태는 기존 설정·승인 원본을 바꾸지 않는다")
    void failedImportPreservesExistingConfiguration() throws Exception {
        given(adminSolapiTemplateClient.findRemoteTemplate("missing")).willReturn(Optional.empty());
        mockMvc.perform(patch("/v1/admin/alimtalks/templates/OVERDUE")
                        .header(HttpHeaders.AUTHORIZATION, adminBearer)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"templateId\":\"missing\",\"enabled\":false}"))
                .andExpect(status().isNotFound());
        for (String form : List.of("IMAGE", "ITEM_LIST", "NONE")) {
            given(adminSolapiTemplateClient.findRemoteTemplate("unsupported"))
                    .willReturn(Optional.of(remote(
                            "pf-test", "unsupported", form, "본문", null, "NONE".equals(form) ? "남은 강조 문구" : null)));
            mockMvc.perform(patch("/v1/admin/alimtalks/templates/OVERDUE")
                            .header(HttpHeaders.AUTHORIZATION, adminBearer)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"templateId\":\"unsupported\"}"))
                    .andExpect(status().isBadRequest());
        }
        entityManager.flush();
        assertThat(templateRow("OVERDUE"))
                .containsEntry("template_id", "overdue-template")
                .containsEntry("enabled", true)
                .containsEntry("body", AdminNotifyRows.OVERDUE_BODY);
    }

    @Test
    @DisplayName("동일 ID 원본이 미지원 형태로 확정되면 무효화하고 조회 실패만으로는 저장본을 잃지 않는다")
    void sameIdentityUnsupportedSyncInvalidatesButLookupFailurePreserves() throws Exception {
        given(adminSolapiTemplateClient.findRemoteTemplate("overdue-template")).willReturn(Optional.empty());
        mockMvc.perform(post("/v1/admin/alimtalks/templates/OVERDUE/sync")
                        .header(HttpHeaders.AUTHORIZATION, adminBearer))
                .andExpect(status().isNotFound());
        assertThat(templateRow("OVERDUE").get("provider_snapshot")).isNotNull();

        given(adminSolapiTemplateClient.findRemoteTemplate("overdue-template"))
                .willReturn(Optional.of(remote("pf-test", "overdue-template", "IMAGE", "본문", null, null)));
        mockMvc.perform(post("/v1/admin/alimtalks/templates/OVERDUE/sync")
                        .header(HttpHeaders.AUTHORIZATION, adminBearer))
                .andExpect(status().isBadRequest());
        entityManager.flush();
        assertThat(templateRow("OVERDUE"))
                .containsEntry("provider_snapshot", null)
                .containsEntry("template_id", "overdue-template")
                .containsEntry("enabled", true);
        mockMvc.perform(get("/v1/admin/alimtalks/templates").header(HttpHeaders.AUTHORIZATION, adminBearer))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.templates[1].sendable").value(false))
                .andExpect(jsonPath("$.templates[1].syncRequired").value(true));
    }

    @Test
    @DisplayName("새 ID의 채널 불일치는 이전 설정을 보존하고 동일 ID 불일치는 저장본을 무효화한다")
    void remoteIdentityMismatchPreservesNewIdConfigurationButInvalidatesExplicitSync() throws Exception {
        String original = jdbcTemplate.queryForObject(
                "select provider_snapshot from alimtalk_templates where type='OVERDUE'", String.class);
        given(adminSolapiTemplateClient.findRemoteTemplate("new-id"))
                .willReturn(Optional.of(remote("pf-other", "new-id", "NONE", "다른 채널 본문", null, null)));
        mockMvc.perform(patch("/v1/admin/alimtalks/templates/OVERDUE")
                        .header(HttpHeaders.AUTHORIZATION, adminBearer)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"pfId\":\"pf-new\",\"templateId\":\"new-id\",\"enabled\":false}"))
                .andExpect(status().isBadRequest());
        entityManager.flush();
        assertThat(templateRow("OVERDUE"))
                .containsEntry("pf_id", "pf-test")
                .containsEntry("template_id", "overdue-template")
                .containsEntry("enabled", true);
        assertThat(jdbcTemplate.queryForObject(
                        "select provider_snapshot from alimtalk_templates where type='OVERDUE'", String.class))
                .isEqualTo(original);

        given(adminSolapiTemplateClient.findRemoteTemplate("overdue-template"))
                .willReturn(Optional.of(remote("pf-other", "overdue-template", "NONE", "다른 채널 본문", null, null)));
        mockMvc.perform(post("/v1/admin/alimtalks/templates/OVERDUE/sync")
                        .header(HttpHeaders.AUTHORIZATION, adminBearer))
                .andExpect(status().isBadRequest());
        entityManager.flush();
        assertThat(templateRow("OVERDUE")).containsEntry("provider_snapshot", null);
    }

    @ParameterizedTest
    @ValueSource(strings = {"PENDING", "INSPECTING", "REJECTED"})
    @DisplayName("미승인 원본도 현재 상태를 저장하되 관리자 발송 가능으로 표시하지 않는다")
    void unapprovedSyncStoresCurrentStatusWithoutBecomingSendable(String approvalStatus) throws Exception {
        given(adminSolapiTemplateClient.findRemoteTemplate("overdue-template"))
                .willReturn(Optional.of(new AdminAlimtalkRemoteTemplate(
                        "overdue-template",
                        "원본",
                        "변경된 승인 본문",
                        List.of(),
                        approvalStatus,
                        "NONE",
                        null,
                        null,
                        "pf-test",
                        "BA",
                        null,
                        null,
                        List.of(),
                        List.of(),
                        null)));
        mockMvc.perform(post("/v1/admin/alimtalks/templates/OVERDUE/sync")
                        .header(HttpHeaders.AUTHORIZATION, adminBearer))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value(approvalStatus))
                .andExpect(jsonPath("$.content").value("변경된 승인 본문"))
                .andExpect(jsonPath("$.sendable").value(false))
                .andExpect(jsonPath("$.syncRequired").value(false));
        entityManager.flush();
        assertThat(templateRow("OVERDUE")).containsEntry("body", "변경된 승인 본문");
        verify(adminSolapiTemplateClient).findRemoteTemplate("overdue-template");
    }

    @Test
    @DisplayName("입력한 번호와 변수값으로 테스트 발송하고 승인 본문으로 렌더링한 내용을 돌려준다")
    void sendsTestAlimtalkWithSuppliedVariables() throws Exception {
        storeSnapshot(remote("pf-test", "overdue-template", "NONE", "#{세대정보}, #{납부액}원이 밀렸습니다.", null, null));
        given(adminSolapiTemplateClient.findRemoteTemplate("overdue-template"))
                .willReturn(Optional.of(new AdminAlimtalkRemoteTemplate(
                        "overdue-template",
                        "미납 안내",
                        "#{세대정보}, #{납부액}원이 밀렸습니다.",
                        List.of("#{세대정보}", "#{납부액}"),
                        "APPROVED")));
        given(adminSolapiAlimtalkSender.submit(any(), any()))
                .willReturn(new AdminAlimtalkSubmission(AdminAlimtalkStatus.SENT, "m-test", "2000"));

        mockMvc.perform(post("/v1/admin/alimtalks/test-sends")
                        .header(HttpHeaders.AUTHORIZATION, adminBearer)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "type": "OVERDUE",
                                  "phone": "010-9999-8888",
                                  "variables": {"#{세대정보}": "101호 홍길동님", "#{납부액}": "350,000"}
                                }
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("SENT"))
                .andExpect(jsonPath("$.messageId").value("m-test"))
                .andExpect(jsonPath("$.providerCode").value("2000"))
                .andExpect(jsonPath("$.renderedContent").value("101호 홍길동님, 350,000원이 밀렸습니다."));

        ArgumentCaptor<AdminAlimtalkDispatch> dispatchCaptor = ArgumentCaptor.forClass(AdminAlimtalkDispatch.class);
        ArgumentCaptor<String> correlationCaptor = ArgumentCaptor.forClass(String.class);
        verify(adminSolapiAlimtalkSender).submit(dispatchCaptor.capture(), correlationCaptor.capture());
        assertThat(dispatchCaptor.getValue())
                .isEqualTo(new AdminAlimtalkDispatch(
                        "01099998888",
                        "pf-test",
                        "overdue-template",
                        Map.of("#{세대정보}", "101호 홍길동님", "#{납부액}", "350,000")));
        assertThat(correlationCaptor.getValue()).startsWith("admin-test-");

        // 테스트 발송은 세입자 발송 이력에 남기지 않는다.
        assertThat(count("alimtalks")).isEqualTo(2);
        assertThat(count("alimtalk_outbox")).isZero();
    }

    @Test
    @DisplayName("승인 템플릿이 요구하는 변수값이 비면 발송하지 않는다")
    void rejectsTestSendWithMissingVariables() throws Exception {
        storeSnapshot(remote("pf-test", "overdue-template", "NONE", "#{세대정보}, #{납부액}원이 밀렸습니다.", null, null));
        given(adminSolapiTemplateClient.findRemoteTemplate("overdue-template"))
                .willReturn(Optional.of(new AdminAlimtalkRemoteTemplate(
                        "overdue-template",
                        "미납 안내",
                        "#{세대정보}, #{납부액}원이 밀렸습니다.",
                        List.of("#{세대정보}", "#{납부액}"),
                        "APPROVED")));

        mockMvc.perform(post("/v1/admin/alimtalks/test-sends")
                        .header(HttpHeaders.AUTHORIZATION, adminBearer)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"type": "OVERDUE", "phone": "010-9999-8888", "variables": {"#{세대정보}": "101호 홍길동님"}}
                                """))
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.type").value("/problems/alimtalk-template-variable-missing"))
                .andExpect(jsonPath("$.detail").value("값이 필요한 변수: #{납부액}"));

        verify(adminSolapiAlimtalkSender, never()).submit(any(), anyString());
    }

    @Test
    @DisplayName("자격 증명이 설정되지 않았으면 템플릿을 보기 전에 503으로 거절한다")
    void rejectsTestSendWhenProviderIsNotConfigured() throws Exception {
        given(adminSolapiAlimtalkSender.isConfigured()).willReturn(false);

        mockMvc.perform(post("/v1/admin/alimtalks/test-sends")
                        .header(HttpHeaders.AUTHORIZATION, adminBearer)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"type": "OVERDUE", "phone": "010-9999-8888", "variables": {"#{납부액}": "350,000"}}
                                """))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.type").value("/problems/alimtalk-unavailable"))
                .andExpect(jsonPath("$.detail").value("알림톡 발송이 설정되지 않았습니다."));

        verify(adminSolapiTemplateClient, never()).findRemoteTemplate(anyString());
        verify(adminSolapiAlimtalkSender, never()).submit(any(), anyString());
    }

    @Test
    @DisplayName("승인 변수 이외 항목의 null 값도 발송 전에 400으로 거부한다")
    void rejectsNullExtraTemplateVariable() throws Exception {
        mockMvc.perform(post("/v1/admin/alimtalks/test-sends")
                        .header(HttpHeaders.AUTHORIZATION, adminBearer)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"type":"OVERDUE","phone":"01012345678",
                                 "variables":{"#{납부액}":"350,000","#{기타}":null}}
                                """))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.type").value("/problems/request-body-invalid"));

        verify(adminSolapiTemplateClient, never()).findRemoteTemplate(anyString());
        verify(adminSolapiAlimtalkSender, never()).submit(any(), anyString());
    }

    @Test
    @DisplayName("꺼진 템플릿도 테스트 발송할 수 있다")
    void allowsTestSendForDisabledTemplate() throws Exception {
        storeSnapshot(remote("pf-test", "overdue-template", "NONE", "#{납부액}원", null, null));
        mockMvc.perform(patch("/v1/admin/alimtalks/templates/{type}", "OVERDUE")
                        .header(HttpHeaders.AUTHORIZATION, adminBearer)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"enabled\": false}"))
                .andExpect(status().isOk());
        given(adminSolapiTemplateClient.findRemoteTemplate("overdue-template"))
                .willReturn(Optional.of(new AdminAlimtalkRemoteTemplate(
                        "overdue-template", "미납 안내", "#{납부액}원", List.of("#{납부액}"), "APPROVED")));
        given(adminSolapiAlimtalkSender.submit(any(), any()))
                .willReturn(new AdminAlimtalkSubmission(AdminAlimtalkStatus.SENT, "m-test", "2000"));

        mockMvc.perform(post("/v1/admin/alimtalks/test-sends")
                        .header(HttpHeaders.AUTHORIZATION, adminBearer)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"type": "OVERDUE", "phone": "010-9999-8888", "variables": {"#{납부액}": "350,000"}}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("SENT"));
    }

    @Test
    @DisplayName("휴대폰 번호 형식이 아니면 400이다")
    void rejectsNonMobilePhone() throws Exception {
        mockMvc.perform(post("/v1/admin/alimtalks/test-sends")
                        .header(HttpHeaders.AUTHORIZATION, adminBearer)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"type": "OVERDUE", "phone": "02-123-4567", "variables": {}}
                                """))
                .andExpect(status().isBadRequest());
    }

    @Test
    @DisplayName("결과를 받지 못한 건을 운영자가 확인한 사실로 종결하면 미해결 집계에서 빠진다")
    void resolvesPendingAttemptWithOperatorFinding() throws Exception {
        Long alimtalkId = seedPendingDueAlimtalk();
        assertThat(unresolvedAttempts()).isEqualTo(1);

        mockMvc.perform(patch("/v1/admin/alimtalks/{alimtalkId}/resolution", alimtalkId)
                        .header(HttpHeaders.AUTHORIZATION, adminBearer)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"status\": \"SENT\", \"messageId\": \"M-console-1\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.alimtalkId").value(alimtalkId))
                .andExpect(jsonPath("$.status").value("SENT"))
                .andExpect(jsonPath("$.messageId").value("M-console-1"))
                // 공급자가 준 코드와 섞이지 않도록 사람이 닫았다는 사실을 남긴다.
                .andExpect(jsonPath("$.providerCode").value("MANUAL"))
                .andExpect(jsonPath("$.billingMonth").value("2026-09"));

        // 매일 반복되던 미해결 건수 운영 알림이 여기서 멎는다.
        assertThat(unresolvedAttempts()).isZero();
    }

    @ParameterizedTest
    @EnumSource(
            value = AdminAlimtalkStatus.class,
            names = {"SENT", "UNKNOWN"})
    @DisplayName("제출한 적 없는 건은 접수 또는 접수 불명으로 종결할 수 없다")
    void rejectsResolutionForUnsubmittedAttempt(AdminAlimtalkStatus requestedStatus) throws Exception {
        Long alimtalkId = alimtalk(4L, AdminAlimtalkType.DUE, AdminAlimtalkTrigger.SCHEDULED);
        Long attemptId = AdminNotifyRows.insertAlimtalkAttempt(jdbcTemplate, alimtalkId, AdminAlimtalkStatus.READY);

        mockMvc.perform(patch("/v1/admin/alimtalks/{alimtalkId}/resolution", alimtalkId)
                        .header(HttpHeaders.AUTHORIZATION, adminBearer)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"status\": \"" + requestedStatus + "\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.type").value("/problems/alimtalk-not-pending"));

        assertThat(attemptStatus(attemptId)).isEqualTo("READY");
    }

    @Test
    @DisplayName("제출 전 좌초한 미납 안내는 미발송으로 닫되 당일 재요청은 열지 않는다")
    void resolvesStrandedManualRequestWithoutSendingAgain() throws Exception {
        Long alimtalkId = alimtalk(4L, AdminAlimtalkType.OVERDUE, AdminAlimtalkTrigger.MANUAL);
        AdminNotifyRows.insertAlimtalkAttempt(jdbcTemplate, alimtalkId, AdminAlimtalkStatus.READY);

        mockMvc.perform(patch("/v1/admin/alimtalks/{alimtalkId}/resolution", alimtalkId)
                        .header(HttpHeaders.AUTHORIZATION, adminBearer)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"status\": \"FAILED\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("FAILED"))
                .andExpect(jsonPath("$.providerCode").value("MANUAL"))
                .andExpect(jsonPath("$.messageId").doesNotExist());

        assertThat(unresolvedAttempts()).isZero();
        // 당일 중복 방지를 소유한 발송 이력은 그대로 남아 같은 날 재요청을 막는다.
        assertThat(jdbcTemplate.queryForObject("""
                        select count(*) from alimtalks
                        where recipient_type = 'TENANT' and recipient_id = 4 and type = 'OVERDUE'
                          and target_date = ? and deleted_at is null
                        """, Long.class, LocalDate.of(2026, 9, 21)))
                .isEqualTo(1);
        verify(adminSolapiAlimtalkSender, never()).submit(any(), anyString());

        mockMvc.perform(patch("/v1/admin/alimtalks/{alimtalkId}/resolution", alimtalkId)
                        .header(HttpHeaders.AUTHORIZATION, adminBearer)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"status\": \"SENT\"}"))
                .andExpect(status().isConflict());
    }

    @Test
    @DisplayName("관리자 미발송 종료는 READY만 닫고 선점된 PENDING과 삭제된 시도는 건드리지 않는다")
    void manualDiscardClosesOnlyActiveReadyAttempts() {
        Long pendingId = latestAttemptId(seedPendingDueAlimtalk());
        Long readyId = AdminNotifyRows.insertAlimtalkAttempt(
                jdbcTemplate,
                alimtalk(5L, AdminAlimtalkType.DUE, AdminAlimtalkTrigger.SCHEDULED),
                AdminAlimtalkStatus.READY);
        Long deletedId = AdminNotifyRows.insertAlimtalkAttempt(
                jdbcTemplate,
                alimtalk(6L, AdminAlimtalkType.DUE, AdminAlimtalkTrigger.SCHEDULED),
                AdminAlimtalkStatus.READY);
        jdbcTemplate.update(
                "update alimtalk_outbox set deleted_at = ? where alimtalk_outbox_event_id = ?",
                LocalDateTime.of(2026, 9, 21, 9, 0),
                deletedId);
        LocalDateTime now = LocalDateTime.of(2026, 9, 21, 10, 0);

        // 납부일 배치의 미발송 종료도 같은 조건을 자기 저장소에 둔다. 이 경계가 갈라지면 제출 중인 건이 거짓 실패로 닫힌다.
        assertThat(adminAlimtalkOutboxRepository.discardReady(readyId, "MANUAL", now))
                .isEqualTo(1);
        assertThat(adminAlimtalkOutboxRepository.discardReady(pendingId, "MANUAL", now))
                .isZero();
        assertThat(adminAlimtalkOutboxRepository.discardReady(deletedId, "MANUAL", now))
                .isZero();

        assertThat(attemptStatus(readyId)).isEqualTo("FAILED");
        assertThat(attemptStatus(pendingId)).isEqualTo("PENDING");
        assertThat(attemptStatus(deletedId)).isEqualTo("READY");
    }

    @Test
    @DisplayName("미해결 상태로 되돌리는 종결은 거부한다")
    void rejectsNonTerminalResolution() throws Exception {
        Long alimtalkId = seedPendingDueAlimtalk();

        mockMvc.perform(patch("/v1/admin/alimtalks/{alimtalkId}/resolution", alimtalkId)
                        .header(HttpHeaders.AUTHORIZATION, adminBearer)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"status\": \"READY\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.type").value("/problems/invalid-request"))
                .andExpect(jsonPath("$.detail").value("종결 상태는 SENT, FAILED, UNKNOWN 중 하나여야 합니다."));

        // 이미 제출한 건이 자동 재전송 대상으로 되돌아가면 안 된다.
        assertThat(unresolvedAttempts()).isEqualTo(1);
    }

    @Test
    @DisplayName("없는 이력은 404다")
    void rejectsResolutionForUnknownAlimtalk() throws Exception {
        mockMvc.perform(patch("/v1/admin/alimtalks/{alimtalkId}/resolution", 999_999L)
                        .header(HttpHeaders.AUTHORIZATION, adminBearer)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"status\": \"UNKNOWN\"}"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.type").value("/problems/alimtalk-not-found"));
    }

    /** 제출했지만 결과를 받지 못한 상태를 만든다. 프로세스가 외부 호출 중에 죽었을 때 남는 모습이다. */
    private Long seedPendingDueAlimtalk() {
        Long alimtalkId = AdminNotifyRows.insertAlimtalk(
                jdbcTemplate,
                ownerId,
                3L,
                AdminAlimtalkType.DUE,
                AdminAlimtalkTrigger.SCHEDULED,
                LocalDate.of(2026, 9, 1),
                LocalDate.of(2026, 9, 20),
                700_000L);
        AdminNotifyRows.insertAlimtalkAttempt(jdbcTemplate, alimtalkId, AdminAlimtalkStatus.PENDING);
        return alimtalkId;
    }

    private Long alimtalk(Long tenantId, AdminAlimtalkType type, AdminAlimtalkTrigger trigger) {
        return AdminNotifyRows.insertAlimtalk(
                jdbcTemplate,
                ownerId,
                tenantId,
                type,
                trigger,
                LocalDate.of(2026, 9, 1),
                LocalDate.of(2026, 9, 21),
                700_000L);
    }

    private Long latestAttemptId(Long alimtalkId) {
        return adminAlimtalkOutboxRepository
                .findFirstByAlimtalkIdAndDeletedAtIsNullOrderByAlimtalkOutboxEventIdDesc(alimtalkId)
                .orElseThrow()
                .getAlimtalkOutboxEventId();
    }

    private String attemptStatus(Long outboxEventId) {
        return jdbcTemplate.queryForObject(
                "select status from alimtalk_outbox where alimtalk_outbox_event_id = ?", String.class, outboxEventId);
    }

    private AdminAlimtalkRemoteTemplate remote(
            String pfId, String templateId, String form, String content, String title, String subtitle) {
        return new AdminAlimtalkRemoteTemplate(
                templateId,
                "안내",
                content,
                List.of(),
                "APPROVED",
                form,
                title,
                subtitle,
                pfId,
                "BA",
                null,
                null,
                List.of(),
                List.of(),
                null);
    }

    private void storeSnapshot(AdminAlimtalkRemoteTemplate remote) {
        entityManager.flush();
        jdbcTemplate.update(
                "update alimtalk_templates set body=?,provider_snapshot=?,synced_at=? where type='OVERDUE'",
                remote.content(),
                snapshotCodec.write(remote.snapshot()),
                LocalDateTime.of(2026, 9, 21, 9, 0));
        entityManager.clear();
    }

    private Map<String, Object> templateRow(String type) {
        return jdbcTemplate.queryForMap(
                "select pf_id, template_id, body, provider_snapshot, enabled from alimtalk_templates where type = ?",
                type);
    }

    private long count(String table) {
        Long count = jdbcTemplate.queryForObject("select count(*) from " + table, Long.class);
        return count == null ? 0 : count;
    }

    /**
     * 일일 발송 점검이 운영 알림으로 올리는 미해결 시도 수다. 집계는 landy-batch가 소유하므로 같은 조건을 SQL로 센다.
     */
    private long unresolvedAttempts() {
        Long count = jdbcTemplate.queryForObject("""
                select count(*) from alimtalk_outbox
                where deleted_at is null and status in ('READY', 'PENDING') and updated_at < ?
                """, Long.class, LocalDateTime.of(2026, 12, 31, 0, 0));
        return count == null ? 0 : count;
    }
}
