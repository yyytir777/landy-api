package com.landy.apis.rental.contract.presentation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Instant;
import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import com.landy.usecases.auth.application.AuthUseCase;
import com.landy.usecases.rental.contract.application.ContractDocumentUseCase;
import com.landy.usecases.rental.contract.application.ContractStoredDocumentUseCase;
import com.landy.usecases.rental.contract.application.dto.ContractDraftResponse;
import com.landy.usecases.rental.contract.application.dto.ContractDraftValues;
import com.landy.usecases.rental.contract.application.dto.ContractStoredDocumentDetailResponse;
import com.landy.usecases.rental.contract.application.dto.ContractStoredDocumentListResponse;
import com.landy.usecases.rental.contract.application.dto.ContractStoredDocumentSummary;
import com.landy.usecases.rental.contract.application.dto.ContractTenantRegistrationCommand;
import com.landy.usecases.rental.contract.application.dto.ContractTenantRegistrationResponse;
import com.landy.usecases.rental.contract.application.dto.SaveContractDraftCommand;
import com.landy.usecases.rental.contract.application.readmodel.ContractDocumentSnapshot;
import com.landy.usecases.rental.contract.application.readmodel.ContractReviewState;
import com.landy.usecases.rental.contract.application.type.ExternalContractAnalysisStatus;
import com.landy.usecases.rental.contract.application.type.ExternalContractDecisionStatus;
import com.landy.usecases.rental.contract.application.type.ExternalContractStoredDocumentStatus;
import com.landy.usecases.rental.tenant.application.type.ExternalBillingCycle;
import com.landy.web.auth.presentation.AuthArgumentResolver;
import com.landy.web.auth.presentation.AuthInterceptor;
import com.landy.web.global.exception.ContractOcrExceptionHandler;
import com.landy.web.global.exception.GlobalExceptionHandler;

/** 신규 문서 경로만으로 사용자 인증·초안 수정·등록·제외·보관 삭제 계약이 완결되는지 확인한다. */
@ExtendWith(MockitoExtension.class)
class ContractDocumentControllerTest {

    private static final UUID UPLOAD_ID = UUID.fromString("00000000-0000-0000-0000-000000000001");
    private static final UUID DOCUMENT_ID = UUID.fromString("00000000-0000-0000-0000-000000000002");
    private static final String DOCUMENT_PATH = "/v1/contract-uploads/" + UPLOAD_ID + "/documents/" + DOCUMENT_ID;
    private static final LocalDateTime NOW = LocalDateTime.of(2026, 10, 3, 12, 0);

    @Mock
    private ContractDocumentUseCase contractDocumentUseCase;

    @Mock
    private ContractStoredDocumentUseCase contractStoredDocumentUseCase;

    @Mock
    private AuthUseCase authUseCase;

    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        lenient().when(authUseCase.authenticate("access", false)).thenReturn(7L);
        mvc = MockMvcBuilders.standaloneSetup(
                        new ContractUploadDocumentController(
                                contractDocumentUseCase, new ContractUploadResponseAssembler()),
                        new ContractStoredDocumentController(contractStoredDocumentUseCase))
                .setCustomArgumentResolvers(new AuthArgumentResolver())
                .setControllerAdvice(new GlobalExceptionHandler(false), new ContractOcrExceptionHandler())
                .addInterceptors(new AuthInterceptor(authUseCase))
                .build();
    }

    @Test
    void reviewRetryAndDiscardReturnReviewDecisionsWithoutOcrFields() throws Exception {
        given(contractDocumentUseCase.retry(7L, UPLOAD_ID.toString(), DOCUMENT_ID.toString(), "retry-key"))
                .willReturn(document(ExternalContractDecisionStatus.PENDING));
        given(contractDocumentUseCase.discard(7L, UPLOAD_ID.toString(), DOCUMENT_ID.toString()))
                .willReturn(document(ExternalContractDecisionStatus.DISCARDED));

        mvc.perform(post(DOCUMENT_PATH + "/retry")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer access")
                        .header("Idempotency-Key", "retry-key"))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.documentId").value(DOCUMENT_ID.toString()))
                .andExpect(jsonPath("$.status").value("PENDING_REVIEW"))
                .andExpect(jsonPath("$.analysisStatus").doesNotExist())
                .andExpect(jsonPath("$.files").isArray());
        mvc.perform(post(DOCUMENT_PATH + "/discard").header(HttpHeaders.AUTHORIZATION, "Bearer access"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("REJECTED"))
                .andExpect(jsonPath("$.analysisStatus").doesNotExist());
        verify(contractDocumentUseCase).retry(7L, UPLOAD_ID.toString(), DOCUMENT_ID.toString(), "retry-key");
        verify(contractDocumentUseCase).discard(7L, UPLOAD_ID.toString(), DOCUMENT_ID.toString());
    }

    @Test
    void draftReadAndWriteKeepRevisionAndNestedRegistrationValues() throws Exception {
        ContractDraftResponse draft = ContractDraftResponse.of(DOCUMENT_ID, 3, values(), List.of(), NOW);
        given(contractDocumentUseCase.getDraft(7L, UPLOAD_ID.toString(), DOCUMENT_ID.toString()))
                .willReturn(draft);
        given(contractDocumentUseCase.saveDraft(eq(7L), eq(UPLOAD_ID.toString()), eq(DOCUMENT_ID.toString()), any()))
                .willReturn(draft);

        mvc.perform(get(DOCUMENT_PATH + "/draft").header(HttpHeaders.AUTHORIZATION, "Bearer access"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.clientRevision").value(3))
                .andExpect(jsonPath("$.values.name").value("홍길동"));
        mvc.perform(put(DOCUMENT_PATH + "/draft")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer access")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"clientRevision\":3,\"values\":{\"name\":\"홍길동\",\"rentPrice\":500000}}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.clientRevision").value(3));
        ArgumentCaptor<SaveContractDraftCommand> command = ArgumentCaptor.forClass(SaveContractDraftCommand.class);
        verify(contractDocumentUseCase)
                .saveDraft(eq(7L), eq(UPLOAD_ID.toString()), eq(DOCUMENT_ID.toString()), command.capture());
        assertThat(command.getValue().clientRevision()).isEqualTo(3);
        assertThat(command.getValue().values().name()).isEqualTo("홍길동");
        assertThat(command.getValue().values().rentPrice()).isEqualTo(500_000L);
        assertThat(command.getValue().values().rentBillingCycle()).isNull();
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "\"rentBillingCycle\":\"YEARLY\"",
                "\"rentChargeFrequency\":\"ONE_TIME\"",
                "\"rentBillingCycle\":\"YEARLY\",\"rentChargeFrequency\":\"ONE_TIME\""
            })
    void sharedDraftAcceptsEquivalentFrequencyFieldsAsOneCanonicalValue(String fields) throws Exception {
        mvc.perform(put(DOCUMENT_PATH + "/draft")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer access")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"clientRevision\":3,\"values\":{\"name\":\"홍길동\"," + fields + "}}"))
                .andExpect(status().isOk());
        ArgumentCaptor<SaveContractDraftCommand> command = ArgumentCaptor.forClass(SaveContractDraftCommand.class);
        verify(contractDocumentUseCase)
                .saveDraft(eq(7L), eq(UPLOAD_ID.toString()), eq(DOCUMENT_ID.toString()), command.capture());
        assertThat(command.getValue().values().rentBillingCycle()).isEqualTo(ExternalBillingCycle.ONE_TIME);
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "\"rentBillingCycle\":\"MONTHLY\",\"rentChargeFrequency\":\"ONE_TIME\"",
                "\"rentBillingCycle\":\"ONE_TIME\"",
                "\"rentChargeFrequency\":\"YEARLY\""
            })
    void sharedDraftRejectsConflictingOrWrongVocabularyWithoutSaving(String fields) throws Exception {
        mvc.perform(put(DOCUMENT_PATH + "/draft")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer access")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"clientRevision\":3,\"values\":{\"name\":\"홍길동\"," + fields + "}}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.type").value("/problems/request-body-invalid"));
        verifyNoInteractions(contractDocumentUseCase);
    }

    @Test
    void draftAndStoredDocumentExposeBothHttpFieldsFromTheSameCanonicalValue() throws Exception {
        ContractDraftValues oneTime = new ContractDraftValues(
                "홍길동", null, null, 8_000_000L, null, null, null, null, ExternalBillingCycle.ONE_TIME, null, null);
        ContractDraftResponse draft = ContractDraftResponse.of(DOCUMENT_ID, 3, oneTime, List.of(), NOW);
        given(contractDocumentUseCase.getDraft(7L, UPLOAD_ID.toString(), DOCUMENT_ID.toString()))
                .willReturn(draft);
        given(contractStoredDocumentUseCase.getDocument(7L, DOCUMENT_ID))
                .willReturn(ContractStoredDocumentDetailResponse.of(
                        DOCUMENT_ID, 2L, ExternalContractStoredDocumentStatus.ACTIVE, draft, NOW, NOW));

        mvc.perform(get(DOCUMENT_PATH + "/draft").header(HttpHeaders.AUTHORIZATION, "Bearer access"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.values.rentChargeFrequency").value("ONE_TIME"))
                .andExpect(jsonPath("$.values.rentBillingCycle").value("YEARLY"));
        mvc.perform(get("/v1/contract-documents/" + DOCUMENT_ID).header(HttpHeaders.AUTHORIZATION, "Bearer access"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.draft.values.rentChargeFrequency").value("ONE_TIME"))
                .andExpect(jsonPath("$.draft.values.rentBillingCycle").value("YEARLY"));
    }

    @Test
    void registrationPreservesNotifySettingAndOptionalOverlapApproval() throws Exception {
        given(contractDocumentUseCase.register(
                        eq(7L), eq(UPLOAD_ID.toString()), eq(DOCUMENT_ID.toString()), eq("register-key"), any()))
                .willReturn(ContractTenantRegistrationResponse.of(
                        DOCUMENT_ID, 91L, ExternalContractDecisionStatus.REGISTERED));

        for (String overlap : List.of("", ",\"allowContractOverlap\":true")) {
            mvc.perform(post(DOCUMENT_PATH + "/registration")
                            .header(HttpHeaders.AUTHORIZATION, "Bearer access")
                            .header("Idempotency-Key", "register-key")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"values\":{\"name\":\"홍길동\"},\"notifyEnabled\":false" + overlap + "}"))
                    .andExpect(status().isCreated())
                    .andExpect(jsonPath("$.tenantId").value(91))
                    .andExpect(jsonPath("$.decisionStatus").value("REGISTERED"));
        }
        ArgumentCaptor<ContractTenantRegistrationCommand> commands =
                ArgumentCaptor.forClass(ContractTenantRegistrationCommand.class);
        verify(contractDocumentUseCase, org.mockito.Mockito.times(2))
                .register(
                        eq(7L),
                        eq(UPLOAD_ID.toString()),
                        eq(DOCUMENT_ID.toString()),
                        eq("register-key"),
                        commands.capture());
        assertThat(commands.getAllValues()).allMatch(command -> !command.notifyEnabled());
        assertThat(commands.getAllValues().getFirst().allowContractOverlap()).isFalse();
        assertThat(commands.getAllValues().getLast().allowContractOverlap()).isTrue();
    }

    @Test
    void invalidDraftAndRegistrationAreRejectedBeforeCallingTheUseCase() throws Exception {
        mvc.perform(put(DOCUMENT_PATH + "/draft")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer access")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"clientRevision\":-1,\"values\":{}}"))
                .andExpect(status().isBadRequest());
        mvc.perform(post(DOCUMENT_PATH + "/registration")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer access")
                        .header("Idempotency-Key", "register-key")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"values\":{\"rentPrice\":-1},\"notifyEnabled\":true}"))
                .andExpect(status().isBadRequest());
        mvc.perform(post(DOCUMENT_PATH + "/retry").header(HttpHeaders.AUTHORIZATION, "Bearer access"))
                .andExpect(status().isBadRequest());
        verifyNoInteractions(contractDocumentUseCase);
    }

    @ParameterizedTest
    @ValueSource(strings = {"{\"values\":{}}", "{\"clientRevision\":null,\"values\":{}}"})
    void draftRevisionMustBePresentBeforeCallingTheUseCase(String body) throws Exception {
        mvc.perform(put(DOCUMENT_PATH + "/draft")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer access")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isBadRequest());
        verifyNoInteractions(contractDocumentUseCase);
    }

    @Test
    void explicitlyProvidedZeroRevisionAndOptionalDraftFieldsKeepTheirHttpSemantics() throws Exception {
        ContractDraftResponse draft = ContractDraftResponse.of(DOCUMENT_ID, 0, values(), List.of(), NOW);
        given(contractDocumentUseCase.saveDraft(eq(7L), eq(UPLOAD_ID.toString()), eq(DOCUMENT_ID.toString()), any()))
                .willReturn(draft);

        mvc.perform(put(DOCUMENT_PATH + "/draft")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer access")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"clientRevision\":0,\"values\":{\"name\":\"홍길동\"}}"))
                .andExpect(status().isOk());
        ArgumentCaptor<SaveContractDraftCommand> command = ArgumentCaptor.forClass(SaveContractDraftCommand.class);
        verify(contractDocumentUseCase)
                .saveDraft(eq(7L), eq(UPLOAD_ID.toString()), eq(DOCUMENT_ID.toString()), command.capture());
        assertThat(command.getValue().clientRevision()).isZero();
        assertThat(command.getValue().values().rentPrice()).isNull();
        assertThat(command.getValue().values().billingTiming()).isNull();
    }

    @Test
    void storedDocumentListDetailAndDeleteUseAuthenticatedOwnership() throws Exception {
        ContractStoredDocumentSummary summary = ContractStoredDocumentSummary.of(
                DOCUMENT_ID, 11L, ExternalContractStoredDocumentStatus.ACTIVE, 3, NOW, NOW);
        ContractStoredDocumentListResponse documents =
                ContractStoredDocumentListResponse.of(List.of(summary), 2, 5, false);
        ContractDraftResponse draft = ContractDraftResponse.of(DOCUMENT_ID, 3, values(), List.of(), NOW);
        ContractStoredDocumentDetailResponse document = ContractStoredDocumentDetailResponse.of(
                DOCUMENT_ID, 11L, ExternalContractStoredDocumentStatus.ACTIVE, draft, NOW, NOW);
        given(contractStoredDocumentUseCase.getDocuments(7L, 11L, 2, 5)).willReturn(documents);
        given(contractStoredDocumentUseCase.getDocument(7L, DOCUMENT_ID)).willReturn(document);

        mvc.perform(get("/v1/contract-documents?propertyId=11&page=2&size=5")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer access"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].documentId").value(DOCUMENT_ID.toString()))
                .andExpect(jsonPath("$.page").value(2))
                .andExpect(jsonPath("$.size").value(5));
        mvc.perform(get("/v1/contract-documents/{id}", DOCUMENT_ID).header(HttpHeaders.AUTHORIZATION, "Bearer access"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.draft.clientRevision").value(3))
                .andExpect(jsonPath("$.status").value("ACTIVE"));
        mvc.perform(delete("/v1/contract-documents/{id}", DOCUMENT_ID)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer access"))
                .andExpect(status().isAccepted());
        verify(contractStoredDocumentUseCase).getDocuments(7L, 11L, 2, 5);
        verify(contractStoredDocumentUseCase).getDocument(7L, DOCUMENT_ID);
        verify(contractStoredDocumentUseCase).delete(7L, DOCUMENT_ID);
    }

    private ContractDraftValues values() {
        return new ContractDraftValues("홍길동", null, null, 500_000L, null, null, null, null, null, null, null);
    }

    private ContractDocumentSnapshot document(ExternalContractDecisionStatus decision) {
        Instant now = Instant.parse("2026-10-03T03:00:00Z");
        return new ContractDocumentSnapshot(
                DOCUMENT_ID.toString(),
                0,
                ExternalContractAnalysisStatus.REVIEW_REQUIRED,
                null,
                decision,
                null,
                null,
                new ContractReviewState(ExternalContractStoredDocumentStatus.ACTIVE, null, 3, 0),
                List.of(),
                now,
                now);
    }
}
