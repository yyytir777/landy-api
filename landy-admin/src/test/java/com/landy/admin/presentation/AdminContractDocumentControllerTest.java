package com.landy.admin.presentation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.Sort;
import org.springframework.data.web.PageableHandlerMethodArgumentResolver;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import com.fasterxml.jackson.annotation.JsonInclude;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import com.landy.admin.application.AdminContractDocumentService;
import com.landy.admin.application.dto.AdminContractDocumentDecisionResponse;
import com.landy.admin.application.dto.AdminContractDocumentDraftResponse;
import com.landy.admin.application.dto.AdminContractDocumentListResponse;
import com.landy.admin.application.dto.AdminContractDocumentSearchCriteria;
import com.landy.admin.application.dto.AdminContractOcrAnalysisCompletionCommand;
import com.landy.admin.application.dto.AdminContractPropertySelection;
import com.landy.admin.application.dto.AdminContractPropertyValues;
import com.landy.admin.application.dto.AdminRegisterContractDocumentCommand;
import com.landy.admin.application.dto.AdminRejectContractDocumentCommand;
import com.landy.admin.global.auth.AdminRequestAttributes;
import com.landy.admin.global.auth.AdminUserIdArgumentResolver;
import com.landy.admin.global.exception.AdminExceptionHandler;
import com.landy.admin.implementation.AdminOperationalDisplayReader;
import com.landy.admin.infra.persistence.AdminOperationalIdentityQueryRepository;
import com.landy.admin.presentation.dto.AdminContractDraftValuesResponse;
import com.landy.contractocr.application.ContractOcrAnalysisService;
import com.landy.contractocr.application.ContractOcrRecoveryService;
import com.landy.contractocr.application.dto.ContractOcrAnalysisResponse;
import com.landy.contractocr.application.dto.ContractOcrDraftValues;
import com.landy.contractocr.application.dto.ContractOcrWarning;
import com.landy.contractocr.domain.type.ContractOcrAnalysisState;
import com.landy.contractocr.domain.type.ContractOcrBillingCycle;
import com.landy.contractocr.domain.type.ContractOcrBillingTiming;
import com.landy.contractocr.domain.type.ContractOcrContractType;
import com.landy.contractocr.domain.type.ContractOcrDraftField;
import com.landy.contractocr.domain.type.ContractOcrWarningCode;
import com.landy.contractocr.global.exception.ContractOcrErrorCode;
import com.landy.contractocr.global.exception.ContractOcrException;

@ExtendWith(MockitoExtension.class)
class AdminContractDocumentControllerTest {

    private static final UUID DOCUMENT_ID = UUID.fromString("00000000-0000-0000-0000-000000000021");
    private static final UUID UPLOAD_ID = UUID.fromString("00000000-0000-0000-0000-000000000020");

    @Mock
    private AdminContractDocumentService documents;

    @Mock
    private ContractOcrAnalysisService analyses;

    @Mock
    private ContractOcrRecoveryService recovery;

    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        AdminOperationalDisplayReader display =
                new AdminOperationalDisplayReader(mock(AdminOperationalIdentityQueryRepository.class));
        mvc = MockMvcBuilders.standaloneSetup(
                        new AdminContractDocumentController(documents, analyses, display),
                        new AdminContractOcrController(documents),
                        new AdminContractUploadRecoveryController(recovery))
                .setCustomArgumentResolvers(
                        new AdminUserIdArgumentResolver(), new PageableHandlerMethodArgumentResolver())
                .setControllerAdvice(new AdminExceptionHandler(false))
                .build();
    }

    @Test
    void draftValuesKeepExplicitNullsWithRuntimeNonNullInclusion() {
        JsonMapper objectMapper = JsonMapper.builder()
                .changeDefaultPropertyInclusion(inclusion -> inclusion.withValueInclusion(JsonInclude.Include.NON_NULL))
                .build();
        ContractOcrDraftValues incompleteValues =
                new ContractOcrDraftValues(null, null, null, null, null, null, null, null, null, null, null);
        AdminContractDraftValuesResponse response = AdminContractDraftValuesResponse.from(incompleteValues);

        JsonNode json = objectMapper.valueToTree(response);

        for (String field : List.of(
                "name",
                "roomNumber",
                "phone",
                "rentPrice",
                "maintenanceFee",
                "depositAmount",
                "paymentDay",
                "billingTiming",
                "rentChargeFrequency",
                "startDate",
                "endDate")) {
            assertThat(json.has(field)).as(field).isTrue();
            assertThat(json.get(field).isNull()).as(field).isTrue();
        }
        assertThat(json.has("contractType")).isFalse();
        assertThat(json.has("parkingEnabled")).isFalse();
        assertThat(json.has("vehicleNumber")).isFalse();
    }

    @Test
    void registrationUsesFlatValidatedValuesAndDoesNotRequestOcr() throws Exception {
        given(documents.register(eq(1L), eq(DOCUMENT_ID), any()))
                .willReturn(new AdminContractDocumentDecisionResponse(DOCUMENT_ID, "REGISTERED", 77L, "COMPLETED"));
        mvc.perform(post("/v1/admin/contract-documents/{id}/registration", DOCUMENT_ID)
                        .requestAttr(AdminRequestAttributes.ADMIN_USER_ID, 1L)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(registration()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("REGISTERED"))
                .andExpect(jsonPath("$.tenantId").value(77))
                .andExpect(jsonPath("$.uploadStatus").value("COMPLETED"));
        ArgumentCaptor<AdminRegisterContractDocumentCommand> values =
                ArgumentCaptor.forClass(AdminRegisterContractDocumentCommand.class);
        verify(documents).register(eq(1L), eq(DOCUMENT_ID), values.capture());
        assertThat(values.getValue().allowContractOverlap()).isFalse();
        assertThat(values.getValue().values().billingTiming()).isEqualTo(ContractOcrBillingTiming.PREPAID);
        assertThat(values.getValue().values().rentBillingCycle()).isEqualTo(ContractOcrBillingCycle.MONTHLY);
        assertThat(values.getValue().values().contractType()).isEqualTo(ContractOcrContractType.ROOM);
        verifyNoInteractions(analyses);
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void registrationIncludesSelectedPropertyAndItsDeferredUpdate(boolean allowContractOverlap) throws Exception {
        given(documents.register(eq(1L), eq(DOCUMENT_ID), any()))
                .willReturn(
                        new AdminContractDocumentDecisionResponse(DOCUMENT_ID, "REGISTERED", 77L, "COMPLETED", 31L));
        mvc.perform(post("/v1/admin/contract-documents/{id}/registration", DOCUMENT_ID)
                        .requestAttr(AdminRequestAttributes.ADMIN_USER_ID, 1L)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(withPropertyFields(
                                "\"propertyId\":31,\"propertyUpdate\":{\"name\":\"선택 건물\",\"address\":null},\"allowContractOverlap\":"
                                        + allowContractOverlap)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.propertyId").value(31));
        ArgumentCaptor<AdminRegisterContractDocumentCommand> command =
                ArgumentCaptor.forClass(AdminRegisterContractDocumentCommand.class);
        verify(documents).register(eq(1L), eq(DOCUMENT_ID), command.capture());
        assertThat(command.getValue().propertySelection())
                .isEqualTo(
                        new AdminContractPropertySelection(31L, new AdminContractPropertyValues("선택 건물", null), null));
        assertThat(command.getValue().allowContractOverlap()).isEqualTo(allowContractOverlap);
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void registrationIncludesANewPropertyWithoutCreatingItSeparately(boolean allowContractOverlap) throws Exception {
        given(documents.register(eq(1L), eq(DOCUMENT_ID), any()))
                .willReturn(
                        new AdminContractDocumentDecisionResponse(DOCUMENT_ID, "REGISTERED", 77L, "COMPLETED", 32L));
        mvc.perform(post("/v1/admin/contract-documents/{id}/registration", DOCUMENT_ID)
                        .requestAttr(AdminRequestAttributes.ADMIN_USER_ID, 1L)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(withPropertyFields(
                                "\"newProperty\":{\"name\":\"새 건물\",\"address\":\"서울\"},\"allowContractOverlap\":"
                                        + allowContractOverlap)))
                .andExpect(status().isOk());
        ArgumentCaptor<AdminRegisterContractDocumentCommand> command =
                ArgumentCaptor.forClass(AdminRegisterContractDocumentCommand.class);
        verify(documents).register(eq(1L), eq(DOCUMENT_ID), command.capture());
        assertThat(command.getValue().propertySelection())
                .isEqualTo(
                        new AdminContractPropertySelection(null, null, new AdminContractPropertyValues("새 건물", "서울")));
        assertThat(command.getValue().allowContractOverlap()).isEqualTo(allowContractOverlap);
    }

    @ParameterizedTest
    @CsvSource({"null,false", "false,false", "true,true"})
    void registrationPassesExplicitOverlapApprovalOutsideDraftValues(String approval, boolean expected)
            throws Exception {
        given(documents.register(eq(1L), eq(DOCUMENT_ID), any()))
                .willReturn(new AdminContractDocumentDecisionResponse(DOCUMENT_ID, "REGISTERED", 77L, "COMPLETED"));
        mvc.perform(post("/v1/admin/contract-documents/{id}/registration", DOCUMENT_ID)
                        .requestAttr(AdminRequestAttributes.ADMIN_USER_ID, 1L)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(withPropertyFields("\"allowContractOverlap\":" + approval)))
                .andExpect(status().isOk());
        ArgumentCaptor<AdminRegisterContractDocumentCommand> command =
                ArgumentCaptor.forClass(AdminRegisterContractDocumentCommand.class);
        verify(documents).register(eq(1L), eq(DOCUMENT_ID), command.capture());
        assertThat(command.getValue().allowContractOverlap()).isEqualTo(expected);
        assertThat(command.getValue().values().name()).isNotBlank();
        verifyNoInteractions(analyses);
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "\"propertyId\":0",
                "\"propertyId\":-1",
                "\"newProperty\":{\"name\":\" \"}",
                "\"propertyUpdate\":{\"address\":\"서울\"}",
                "\"propertyId\":31,\"newProperty\":{\"name\":\"새 건물\"}",
                "\"propertyUpdate\":{\"name\":\"기존\"},\"newProperty\":{\"name\":\"새 건물\"}"
            })
    void invalidPropertyInputDoesNotReachTheDecisionService(String fields) throws Exception {
        mvc.perform(post("/v1/admin/contract-documents/{id}/registration", DOCUMENT_ID)
                        .requestAttr(AdminRequestAttributes.ADMIN_USER_ID, 1L)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(withPropertyFields(fields)))
                .andExpect(status().isBadRequest());
        mvc.perform(post("/v1/admin/contract-documents/{id}/registration", DOCUMENT_ID)
                        .requestAttr(AdminRequestAttributes.ADMIN_USER_ID, 1L)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(withPropertyFields(fields + ",\"allowContractOverlap\":true")))
                .andExpect(status().isBadRequest());
        verifyNoInteractions(documents, analyses);
    }

    @Test
    void propertyInputUsesUnicodeCodePointLengthLikeThePropertyApi() throws Exception {
        given(documents.register(eq(1L), eq(DOCUMENT_ID), any()))
                .willReturn(
                        new AdminContractDocumentDecisionResponse(DOCUMENT_ID, "REGISTERED", 77L, "COMPLETED", 32L));
        String boundary = "🏠".repeat(255);
        mvc.perform(post("/v1/admin/contract-documents/{id}/registration", DOCUMENT_ID)
                        .requestAttr(AdminRequestAttributes.ADMIN_USER_ID, 1L)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(withPropertyFields(
                                "\"newProperty\":{\"name\":\"" + boundary + "\",\"address\":\"" + boundary + "\"}")))
                .andExpect(status().isOk());
        mvc.perform(post("/v1/admin/contract-documents/{id}/registration", DOCUMENT_ID)
                        .requestAttr(AdminRequestAttributes.ADMIN_USER_ID, 1L)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(withPropertyFields("\"newProperty\":{\"name\":\"" + boundary + "🏠\"}")))
                .andExpect(status().isBadRequest());
    }

    @Test
    void propertyInputEnforcesDatabaseColumnLengths() throws Exception {
        for (String fields : List.of(
                "\"newProperty\":{\"name\":\"" + "가".repeat(256) + "\"}",
                "\"propertyUpdate\":{\"name\":\"건물\",\"address\":\"" + "가".repeat(256) + "\"}")) {
            mvc.perform(post("/v1/admin/contract-documents/{id}/registration", DOCUMENT_ID)
                            .requestAttr(AdminRequestAttributes.ADMIN_USER_ID, 1L)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(withPropertyFields(fields)))
                    .andExpect(status().isBadRequest());
        }
        verifyNoInteractions(documents, analyses);
    }

    private String withPropertyFields(String fields) {
        String body = registration().stripTrailing();
        return body.substring(0, body.length() - 1) + "," + fields + "}";
    }

    @Test
    void invalidRegistrationDoesNotReachTheDecisionService() throws Exception {
        mvc.perform(post("/v1/admin/contract-documents/{id}/registration", DOCUMENT_ID)
                        .requestAttr(AdminRequestAttributes.ADMIN_USER_ID, 1L)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(registration().replace("010-1234-5678", "01012345678")))
                .andExpect(status().isBadRequest());
        verifyNoInteractions(documents, analyses);
    }

    @Test
    void rejectionRequiresOneOfTheDeclaredReasons() throws Exception {
        mvc.perform(post("/v1/admin/contract-documents/{id}/rejection", DOCUMENT_ID)
                        .requestAttr(AdminRequestAttributes.ADMIN_USER_ID, 1L)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isBadRequest());
        mvc.perform(post("/v1/admin/contract-documents/{id}/rejection", DOCUMENT_ID)
                        .requestAttr(AdminRequestAttributes.ADMIN_USER_ID, 1L)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reason\":\"OTHER\"}"))
                .andExpect(status().isBadRequest());
        verify(documents, never()).reject(any(), any(), any());
    }

    @ParameterizedTest
    @CsvSource({"null,true", "true,true", "false,false"})
    void rejectionPassesTheNotificationPolicy(String notifyUser, boolean expected) throws Exception {
        AdminRejectContractDocumentCommand command = new AdminRejectContractDocumentCommand("DUPLICATE", expected);
        given(documents.reject(1L, DOCUMENT_ID, command))
                .willReturn(new AdminContractDocumentDecisionResponse(DOCUMENT_ID, "REJECTED", null, "COMPLETED"));

        mvc.perform(post("/v1/admin/contract-documents/{id}/rejection", DOCUMENT_ID)
                        .requestAttr(AdminRequestAttributes.ADMIN_USER_ID, 1L)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reason\":\"DUPLICATE\",\"notifyUser\":" + notifyUser + "}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("REJECTED"));

        verify(documents).reject(1L, DOCUMENT_ID, command);
        verifyNoInteractions(analyses);
    }

    @Test
    void rejectionPassesTrimmedCustomMessageAndRejectsMoreThan255Characters() throws Exception {
        AdminRejectContractDocumentCommand command =
                new AdminRejectContractDocumentCommand("UNREADABLE", true, "서명 부분을 다시 촬영해 주세요.");
        given(documents.reject(1L, DOCUMENT_ID, command))
                .willReturn(new AdminContractDocumentDecisionResponse(DOCUMENT_ID, "REJECTED", null, "COMPLETED"));
        mvc.perform(post("/v1/admin/contract-documents/{id}/rejection", DOCUMENT_ID)
                        .requestAttr(AdminRequestAttributes.ADMIN_USER_ID, 1L)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reason\":\"UNREADABLE\",\"notificationMessage\":\"  서명 부분을 다시 촬영해 주세요.  \"}"))
                .andExpect(status().isOk());
        verify(documents).reject(1L, DOCUMENT_ID, command);

        mvc.perform(post("/v1/admin/contract-documents/{id}/rejection", DOCUMENT_ID)
                        .requestAttr(AdminRequestAttributes.ADMIN_USER_ID, 1L)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reason\":\"UNREADABLE\",\"notificationMessage\":\"" + "가".repeat(256) + "\"}"))
                .andExpect(status().isBadRequest());
        verifyNoMoreInteractions(documents);
    }

    @ParameterizedTest
    @CsvSource({"true,'   '", "false,'직접 쓴 문구'"})
    void blankOrDisabledRejectionMessageKeepsTheDefaultPolicy(boolean notifyUser, String message) throws Exception {
        AdminRejectContractDocumentCommand command = new AdminRejectContractDocumentCommand("DUPLICATE", notifyUser);
        given(documents.reject(1L, DOCUMENT_ID, command))
                .willReturn(new AdminContractDocumentDecisionResponse(DOCUMENT_ID, "REJECTED", null, "COMPLETED"));
        mvc.perform(post("/v1/admin/contract-documents/{id}/rejection", DOCUMENT_ID)
                        .requestAttr(AdminRequestAttributes.ADMIN_USER_ID, 1L)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reason\":\"DUPLICATE\",\"notifyUser\":" + notifyUser
                                + ",\"notificationMessage\":\"" + message + "\"}"))
                .andExpect(status().isOk());
        verify(documents).reject(1L, DOCUMENT_ID, command);
    }

    @Test
    void rejectionMessageLimitIsAppliedAfterTrimmingAndDisabledMessagesAreIgnored() throws Exception {
        String maximumMessage = "가".repeat(255);
        AdminRejectContractDocumentCommand maximum =
                new AdminRejectContractDocumentCommand("UNREADABLE", true, maximumMessage);
        AdminRejectContractDocumentCommand silent = new AdminRejectContractDocumentCommand("DUPLICATE", false);
        given(documents.reject(1L, DOCUMENT_ID, maximum))
                .willReturn(new AdminContractDocumentDecisionResponse(DOCUMENT_ID, "REJECTED", null, "COMPLETED"));
        given(documents.reject(1L, DOCUMENT_ID, silent))
                .willReturn(new AdminContractDocumentDecisionResponse(DOCUMENT_ID, "REJECTED", null, "COMPLETED"));

        mvc.perform(post("/v1/admin/contract-documents/{id}/rejection", DOCUMENT_ID)
                        .requestAttr(AdminRequestAttributes.ADMIN_USER_ID, 1L)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reason\":\"UNREADABLE\",\"notificationMessage\":\"  " + maximumMessage + "  \"}"))
                .andExpect(status().isOk());
        mvc.perform(post("/v1/admin/contract-documents/{id}/rejection", DOCUMENT_ID)
                        .requestAttr(AdminRequestAttributes.ADMIN_USER_ID, 1L)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reason\":\"DUPLICATE\",\"notifyUser\":false,\"notificationMessage\":\""
                                + "가".repeat(256) + "\"}"))
                .andExpect(status().isOk());
        verify(documents).reject(1L, DOCUMENT_ID, maximum);
        verify(documents).reject(1L, DOCUMENT_ID, silent);
    }

    @Test
    void storageRecoveryReportsAttemptsRatherThanSuccesses() throws Exception {
        // 회수 단계의 순서(이전 worker 실행 → 사용자·관리자 작업 → 결과 알림)는 contract-ocr 회수 서비스가 지킨다.
        given(recovery.recoverLegacyPending(100)).willReturn(7);
        mvc.perform(post("/v1/admin/contract-uploads/storage-retries")
                        .requestAttr(AdminRequestAttributes.ADMIN_USER_ID, 1L))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.attempted").value(7))
                .andExpect(jsonPath("$.succeeded").doesNotExist());
        verify(recovery).recoverLegacyPending(100);
        verifyNoMoreInteractions(recovery);
    }

    @Test
    void optionalOcrOnlyCallsTheAnalysisServiceAndNoResultReturnsNoContent() throws Exception {
        given(analyses.requestAnalysis(1L, DOCUMENT_ID))
                .willReturn(new ContractOcrAnalysisResponse(
                        UUID.randomUUID(),
                        DOCUMENT_ID,
                        ContractOcrAnalysisState.QUEUED,
                        Instant.parse("2026-09-29T00:15:00Z"),
                        null,
                        List.of(),
                        null,
                        Instant.parse("2026-09-29T00:00:00Z")));
        given(analyses.findLatest(DOCUMENT_ID)).willReturn(Optional.empty());
        mvc.perform(post("/v1/admin/contract-documents/{id}/ocr-analyses", DOCUMENT_ID)
                        .requestAttr(AdminRequestAttributes.ADMIN_USER_ID, 1L))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.analysisId").exists())
                .andExpect(jsonPath("$.status").value("QUEUED"));
        mvc.perform(get("/v1/admin/contract-documents/{id}/ocr-analyses/latest", DOCUMENT_ID)
                        .requestAttr(AdminRequestAttributes.ADMIN_USER_ID, 1L))
                .andExpect(status().isNoContent());
        verifyNoInteractions(documents);
    }

    @Test
    void documentSortIsBoundWithoutChangingZeroBasedPageContract() throws Exception {
        given(documents.list(
                        "PENDING",
                        null,
                        AdminContractDocumentSearchCriteria.EMPTY,
                        1,
                        2,
                        Sort.by(Sort.Direction.DESC, "createdAt")))
                .willReturn(new AdminContractDocumentListResponse(List.of(), 1, 2, 3));
        mvc.perform(get("/v1/admin/contract-documents")
                        .param("page", "1")
                        .param("size", "2")
                        .param("sort", "createdAt,desc")
                        .requestAttr(AdminRequestAttributes.ADMIN_USER_ID, 1L))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.page").value(1))
                .andExpect(jsonPath("$.totalElements").value(3));
        verify(documents)
                .list(
                        "PENDING",
                        null,
                        AdminContractDocumentSearchCriteria.EMPTY,
                        1,
                        2,
                        Sort.by(Sort.Direction.DESC, "createdAt"));
    }

    @Test
    void analysisWarningUsesTheSameCanonicalFieldAsTheAdminForm() throws Exception {
        given(analyses.findLatest(DOCUMENT_ID))
                .willReturn(Optional.of(new ContractOcrAnalysisResponse(
                        UUID.randomUUID(),
                        DOCUMENT_ID,
                        ContractOcrAnalysisState.SUCCEEDED,
                        Instant.parse("2026-09-29T00:15:00Z"),
                        null,
                        List.of(new ContractOcrWarning(
                                ContractOcrDraftField.rentBillingCycle,
                                ContractOcrWarningCode.AMBIGUOUS_VALUE,
                                "임대료 납부 유형을 확인해 주세요.")),
                        null,
                        Instant.parse("2026-09-29T00:00:00Z"))));
        mvc.perform(get("/v1/admin/contract-documents/{id}/ocr-analyses/latest", DOCUMENT_ID)
                        .requestAttr(AdminRequestAttributes.ADMIN_USER_ID, 1L))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.warnings[0].field").value("rentChargeFrequency"))
                .andExpect(jsonPath("$.warnings[0].code").value("AMBIGUOUS_VALUE"))
                .andExpect(jsonPath("$.warnings[0].message").value("임대료 납부 유형을 확인해 주세요."));
    }

    @Test
    void newListPassesUploadFilterAndLegacyCompletionKeepsItsBodyAndStatus() throws Exception {
        given(documents.list("PENDING", UPLOAD_ID, AdminContractDocumentSearchCriteria.EMPTY, 0, 20))
                .willReturn(new AdminContractDocumentListResponse(List.of(), 0, 20, 0));
        mvc.perform(get("/v1/admin/contract-documents")
                        .param("uploadId", UPLOAD_ID.toString())
                        .requestAttr(AdminRequestAttributes.ADMIN_USER_ID, 1L))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.page").value(0));
        verify(documents).list("PENDING", UPLOAD_ID, AdminContractDocumentSearchCriteria.EMPTY, 0, 20);
        mvc.perform(post("/v1/admin/contract-ocr/documents/{id}/analysis-completion", DOCUMENT_ID)
                        .requestAttr(AdminRequestAttributes.ADMIN_USER_ID, 1L)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"values\":" + registration().replace(",\"rentChargeFrequency\":\"MONTHLY\"", "")
                                + "}"))
                .andExpect(status().isAccepted());
        ArgumentCaptor<AdminContractOcrAnalysisCompletionCommand> completion =
                ArgumentCaptor.forClass(AdminContractOcrAnalysisCompletionCommand.class);
        verify(documents).completeAnalysis(eq(1L), eq(DOCUMENT_ID), completion.capture());
        assertThat(completion.getValue().values().billingTiming()).isNull();
        assertThat(completion.getValue().values().rentBillingCycle()).isNull();
        assertThat(completion.getValue().values().contractType()).isNull();
        assertThat(completion.getValue().values().name()).isEqualTo("입주자");
    }

    @Test
    void legacyListRejectsNegativePageAndEmptySizeAsQueryErrors() throws Exception {
        // 예전에는 페이지 요청 생성의 IllegalArgumentException이 처리되지 않은 예외(500)가 됐다.
        mvc.perform(get("/v1/admin/contract-ocr/documents").param("page", "-1"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.type").value("/problems/query-param-invalid"));
        mvc.perform(get("/v1/admin/contract-ocr/documents").param("size", "0"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.type").value("/problems/query-param-invalid"));
        verifyNoInteractions(documents);
    }

    // 기존 등록 재시도 경로는 응답 코드를 유지하면서 분석 완료와 같은 수동 등록 작업을 사용한다.
    @Test
    void legacyRegistrationRetrySharesTheCompletionStep() throws Exception {
        mvc.perform(post("/v1/admin/contract-ocr/documents/{id}/registration-retry", DOCUMENT_ID)
                        .requestAttr(AdminRequestAttributes.ADMIN_USER_ID, 1L)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"values\":" + registration() + "}"))
                .andExpect(status().isAccepted());
        ArgumentCaptor<AdminContractOcrAnalysisCompletionCommand> completion =
                ArgumentCaptor.forClass(AdminContractOcrAnalysisCompletionCommand.class);
        verify(documents).completeAnalysis(eq(1L), eq(DOCUMENT_ID), completion.capture());
        assertThat(completion.getValue().values().name()).isEqualTo("입주자");
    }

    @Test
    void draftPreservesStoredValuesAndDoesNotRequestOcr() throws Exception {
        ContractOcrDraftValues values = new ContractOcrDraftValues(
                "검수 임차인",
                "101",
                "010-1234-5678",
                500000L,
                50000L,
                10000000L,
                5,
                ContractOcrBillingTiming.POSTPAID,
                ContractOcrBillingCycle.ONE_TIME,
                LocalDate.of(2026, 9, 1),
                LocalDate.of(2027, 8, 31),
                ContractOcrContractType.ROOM,
                true,
                "12가3456");
        AdminContractDocumentDraftResponse response =
                AdminContractDocumentDraftResponse.of(DOCUMENT_ID.toString(), values);
        given(documents.findDraft(1L, DOCUMENT_ID)).willReturn(Optional.of(response));

        mvc.perform(get("/v1/admin/contract-documents/{id}/draft", DOCUMENT_ID)
                        .requestAttr(AdminRequestAttributes.ADMIN_USER_ID, 1L))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.documentId").value(DOCUMENT_ID.toString()))
                .andExpect(jsonPath("$.values.name").value("검수 임차인"))
                .andExpect(jsonPath("$.values.billingTiming").value("POSTPAID"))
                .andExpect(jsonPath("$.values.rentBillingCycle").doesNotExist())
                .andExpect(jsonPath("$.values.rentChargeFrequency").value("ONE_TIME"))
                .andExpect(jsonPath("$.values.parkingEnabled").value(true))
                .andExpect(jsonPath("$.values.vehicleNumber").value("12가3456"));
        verify(documents).findDraft(1L, DOCUMENT_ID);
        verifyNoInteractions(analyses);
    }

    @Test
    void missingActiveDraftReturnsNoContentButMissingDocumentRemainsNotFound() throws Exception {
        given(documents.findDraft(1L, DOCUMENT_ID)).willReturn(Optional.empty());
        mvc.perform(get("/v1/admin/contract-documents/{id}/draft", DOCUMENT_ID)
                        .requestAttr(AdminRequestAttributes.ADMIN_USER_ID, 1L))
                .andExpect(status().isNoContent())
                .andExpect(content().string(""));

        given(documents.findDraft(1L, DOCUMENT_ID))
                .willThrow(ContractOcrException.of(ContractOcrErrorCode.CONTRACT_OCR_DOCUMENT_NOT_FOUND));
        mvc.perform(get("/v1/admin/contract-documents/{id}/draft", DOCUMENT_ID)
                        .requestAttr(AdminRequestAttributes.ADMIN_USER_ID, 1L))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.type").value("/problems/contract-ocr-document-not-found"));
    }

    @Test
    void registrationAcceptsOnlyCanonicalFrequencyAndRejectsYearly() throws Exception {
        given(documents.register(eq(1L), eq(DOCUMENT_ID), any()))
                .willReturn(new AdminContractDocumentDecisionResponse(DOCUMENT_ID, "REGISTERED", 77L, "COMPLETED"));
        String canonical = registration()
                .replace("\"rentChargeFrequency\":\"MONTHLY\"", "\"rentChargeFrequency\":\"ONE_TIME\"")
                .replace("\"name\":", "\"endDate\":\"2027-04-30\",\"name\":");
        mvc.perform(post("/v1/admin/contract-documents/{id}/registration", DOCUMENT_ID)
                        .requestAttr(AdminRequestAttributes.ADMIN_USER_ID, 1L)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(canonical))
                .andExpect(status().isOk());
        ArgumentCaptor<AdminRegisterContractDocumentCommand> command =
                ArgumentCaptor.forClass(AdminRegisterContractDocumentCommand.class);
        verify(documents).register(eq(1L), eq(DOCUMENT_ID), command.capture());
        assertThat(command.getValue().values().rentBillingCycle()).isEqualTo(ContractOcrBillingCycle.ONE_TIME);
        mvc.perform(post("/v1/admin/contract-documents/{id}/registration", DOCUMENT_ID)
                        .requestAttr(AdminRequestAttributes.ADMIN_USER_ID, 1L)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(canonical.replace("ONE_TIME", "YEARLY")))
                .andExpect(status().isBadRequest());
    }

    @Test
    void registrationRequiresCanonicalFrequencyInsteadOfDefaultingALegacyOneTimeToMonthly() throws Exception {
        mvc.perform(post("/v1/admin/contract-documents/{id}/registration", DOCUMENT_ID)
                        .requestAttr(AdminRequestAttributes.ADMIN_USER_ID, 1L)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(registration()
                                .replace("\"rentChargeFrequency\":\"MONTHLY\"", "\"rentBillingCycle\":\"YEARLY\"")))
                .andExpect(status().isBadRequest());
        verifyNoInteractions(documents);
    }

    @ParameterizedTest
    @ValueSource(strings = {"031-234-5678", "051-234-5678", "02-2345-6789"})
    void registersAReviewedContractWithARegionalContact(String phone) throws Exception {
        given(documents.register(eq(1L), eq(DOCUMENT_ID), any()))
                .willReturn(new AdminContractDocumentDecisionResponse(DOCUMENT_ID, "REGISTERED", 77L, "COMPLETED"));
        mvc.perform(post("/v1/admin/contract-documents/{id}/registration", DOCUMENT_ID)
                        .requestAttr(AdminRequestAttributes.ADMIN_USER_ID, 1L)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(registration().replace("010-1234-5678", phone)))
                .andExpect(status().isOk());
        ArgumentCaptor<AdminRegisterContractDocumentCommand> command =
                ArgumentCaptor.forClass(AdminRegisterContractDocumentCommand.class);
        verify(documents).register(eq(1L), eq(DOCUMENT_ID), command.capture());
        assertThat(command.getValue().values().phone()).isEqualTo(phone);
    }

    private String registration() {
        return """
                {"name":"입주자","roomNumber":"101","phone":"010-1234-5678","rentPrice":500000,
                 "maintenanceFee":50000,"depositAmount":10000000,"paymentDay":5,"startDate":"2026-09-01","rentChargeFrequency":"MONTHLY"}
                """;
    }
}
