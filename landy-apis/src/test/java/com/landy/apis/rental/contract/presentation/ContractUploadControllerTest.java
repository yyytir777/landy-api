package com.landy.apis.rental.contract.presentation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.net.URI;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import com.landy.usecases.auth.application.AuthUseCase;
import com.landy.usecases.rental.contract.application.ContractJobListScope;
import com.landy.usecases.rental.contract.application.ContractJobPage;
import com.landy.usecases.rental.contract.application.ContractJobUseCase;
import com.landy.usecases.rental.contract.application.dto.CommitContractJobCommand;
import com.landy.usecases.rental.contract.application.dto.ContractJobCreationResult;
import com.landy.usecases.rental.contract.application.dto.ContractUploadCompletionResponse;
import com.landy.usecases.rental.contract.application.dto.ContractUploadDescriptor;
import com.landy.usecases.rental.contract.application.dto.CreateContractJobCommand;
import com.landy.usecases.rental.contract.application.dto.CreateContractSourceCommand;
import com.landy.usecases.rental.contract.application.readmodel.ContractDocumentSnapshot;
import com.landy.usecases.rental.contract.application.readmodel.ContractJobSnapshot;
import com.landy.usecases.rental.contract.application.readmodel.ContractReviewState;
import com.landy.usecases.rental.contract.application.readmodel.ContractSourceSnapshot;
import com.landy.usecases.rental.contract.application.type.ExternalContractAnalysisStatus;
import com.landy.usecases.rental.contract.application.type.ExternalContractDecisionStatus;
import com.landy.usecases.rental.contract.application.type.ExternalContractJobStatus;
import com.landy.usecases.rental.contract.application.type.ExternalContractSourceStatus;
import com.landy.usecases.rental.contract.application.type.ExternalContractStoredDocumentStatus;
import com.landy.web.auth.presentation.AuthArgumentResolver;
import com.landy.web.auth.presentation.AuthInterceptor;
import com.landy.web.global.exception.ContractOcrExceptionHandler;
import com.landy.web.global.exception.GlobalExceptionHandler;

/** 사용자 업로드 HTTP 입력과 인증된 ID 전달, PUT 응답 및 검수 상태의 직렬화를 검증한다. */
@ExtendWith(MockitoExtension.class)
class ContractUploadControllerTest {

    private static final UUID UPLOAD_ID = UUID.fromString("00000000-0000-0000-0000-000000000001");
    private static final UUID DOCUMENT_ID = UUID.fromString("00000000-0000-0000-0000-000000000002");
    private static final UUID FILE_ID = UUID.fromString("00000000-0000-0000-0000-000000000003");
    private static final Instant NOW = Instant.parse("2026-09-29T00:00:00Z");
    private static final String CHECKSUM = "A".repeat(43) + "=";

    @Mock
    private ContractJobUseCase contractJobUseCase;

    @Mock
    private AuthUseCase authUseCase;

    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        // 인증 자체는 별도 검증한다. 여기서는 실제 HTTP 인터셉터와 공개 인증 계약으로 요청자 ID 전달을 검증한다.
        lenient().when(authUseCase.authenticate("access", false)).thenReturn(1L);
        mvc = MockMvcBuilders.standaloneSetup(
                        new ContractUploadController(contractJobUseCase, new ContractUploadResponseAssembler()))
                .setCustomArgumentResolvers(new AuthArgumentResolver())
                .setControllerAdvice(new GlobalExceptionHandler(false), new ContractOcrExceptionHandler())
                .addInterceptors(new AuthInterceptor(authUseCase))
                .build();
    }

    @Test
    void creationForwardsMetadataAndReturnsPutHeaders() throws Exception {
        ContractUploadDescriptor descriptor = ContractUploadDescriptor.ofPut(
                URI.create("https://s3.example/original"), Map.of("if-none-match", "*"), NOW.plusSeconds(60));
        ContractJobCreationResult creation = ContractJobCreationResult.of(
                snapshot(ExternalContractJobStatus.UPLOADING, ExternalContractDecisionStatus.PENDING),
                Map.of(FILE_ID.toString(), descriptor));
        given(contractJobUseCase.createPutJob(eq(1L), eq("create-key"), any())).willReturn(creation);
        mvc.perform(post("/v1/contract-uploads")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer access")
                        .header("Idempotency-Key", "create-key")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(createBody()))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.uploadId").value(UPLOAD_ID.toString()))
                .andExpect(jsonPath("$.status").value("UPLOADING"))
                .andExpect(jsonPath("$.documents[0].files[0].fileId").value(FILE_ID.toString()))
                .andExpect(jsonPath("$.documents[0].files[0].uploadDescriptor.method")
                        .value("PUT"))
                .andExpect(jsonPath("$.documents[0].files[0].uploadDescriptor.headers.if-none-match")
                        .value("*"))
                .andExpect(jsonPath("$.documents[0].files[0].uploadDescriptor.fields")
                        .doesNotExist());
        ArgumentCaptor<CreateContractJobCommand> command = ArgumentCaptor.forClass(CreateContractJobCommand.class);
        verify(contractJobUseCase).createPutJob(eq(1L), eq("create-key"), command.capture());
        assertThat(command.getValue().propertyId()).isEqualTo(11L);
        assertThat(command.getValue().documents()).hasSize(1);
        assertThat(command.getValue().documents().getFirst().sources())
                .containsExactly(new CreateContractSourceCommand(0, "image/jpeg", 10, CHECKSUM));
    }

    @Test
    void completedCreationResponseKeepsDecisionTimeAndDoesNotExposeStorageLocations() throws Exception {
        ContractJobCreationResult creation = ContractJobCreationResult.of(
                snapshot(ExternalContractJobStatus.COMPLETED, ExternalContractDecisionStatus.REGISTERED), Map.of());
        given(contractJobUseCase.createPutJob(eq(1L), eq("replayed-key"), any()))
                .willReturn(creation);

        mvc.perform(post("/v1/contract-uploads")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer access")
                        .header("Idempotency-Key", "replayed-key")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(createBody()))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("COMPLETED"))
                .andExpect(jsonPath("$.completedAt").value(NOW.plusSeconds(90).toString()))
                .andExpect(jsonPath("$.documents[0].status").value("REGISTERED"))
                .andExpect(jsonPath("$.documents[0].tenantId").value(91))
                .andExpect(jsonPath("$.documents[0].files[0].uploadDescriptor").doesNotExist())
                .andExpect(jsonPath("$.documents[0].files[0].objectKey").doesNotExist())
                .andExpect(jsonPath("$.documents[0].files[0].objectVersionId").doesNotExist())
                .andExpect(result -> assertThat(result.getResponse().getContentAsString())
                        .doesNotContain(
                                "contracts/users/1/originals/private-upload.png", "sensitive-original-version"));
    }

    @Test
    void analysisCompletionWithPendingDecisionRemainsSubmittedInNewApi() throws Exception {
        given(contractJobUseCase.getJob(1L, UPLOAD_ID.toString()))
                .willReturn(snapshot(ExternalContractJobStatus.COMPLETED, ExternalContractDecisionStatus.PENDING));
        mvc.perform(get("/v1/contract-uploads/{id}", UPLOAD_ID).header(HttpHeaders.AUTHORIZATION, "Bearer access"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("SUBMITTED"))
                .andExpect(jsonPath("$.documents[0].status").value("PENDING_REVIEW"))
                .andExpect(jsonPath("$.completedAt").isEmpty());
    }

    @Test
    void manualReviewWithoutDraftRemainsSubmittedAndIncludedInPendingCounts() throws Exception {
        var pending = pendingManualReview(null);
        given(contractJobUseCase.getJob(1L, UPLOAD_ID.toString())).willReturn(pending);
        given(contractJobUseCase.getJobs(1L, ContractJobListScope.ACTIVE, 1, 20))
                .willReturn(new ContractJobPage(List.of(pending), false));

        mvc.perform(get("/v1/contract-uploads/{id}", UPLOAD_ID).header(HttpHeaders.AUTHORIZATION, "Bearer access"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("SUBMITTED"))
                .andExpect(jsonPath("$.completedAt").isEmpty())
                .andExpect(jsonPath("$.documents[0].status").value("PENDING_REVIEW"));
        mvc.perform(get("/v1/contract-uploads").header(HttpHeaders.AUTHORIZATION, "Bearer access"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].status").value("SUBMITTED"))
                .andExpect(jsonPath("$.items[0].pendingDocuments").value(1))
                .andExpect(jsonPath("$.items[0].registeredDocuments").value(0))
                .andExpect(jsonPath("$.items[0].rejectedDocuments").value(0));
        verify(contractJobUseCase).getJobs(1L, ContractJobListScope.ACTIVE, 1, 20);
    }

    @Test
    void completedRegistrationAndListCarryTheLinkedTenantAndDecisionCounts() throws Exception {
        var completed = snapshot(ExternalContractJobStatus.COMPLETED, ExternalContractDecisionStatus.REGISTERED);
        given(contractJobUseCase.getJob(1L, UPLOAD_ID.toString())).willReturn(completed);
        given(contractJobUseCase.getJobs(1L, ContractJobListScope.ACTIVE, 1, 20))
                .willReturn(new ContractJobPage(List.of(completed), false));
        mvc.perform(get("/v1/contract-uploads/{id}", UPLOAD_ID).header(HttpHeaders.AUTHORIZATION, "Bearer access"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("COMPLETED"))
                .andExpect(jsonPath("$.completedAt").value(NOW.plusSeconds(90).toString()))
                .andExpect(jsonPath("$.documents[0].tenantId").value(91));

        mvc.perform(get("/v1/contract-uploads").header(HttpHeaders.AUTHORIZATION, "Bearer access"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].registeredDocuments").value(1))
                .andExpect(jsonPath("$.items[0].pendingDocuments").value(0))
                .andExpect(jsonPath("$.page").value(1));
    }

    @Test
    void olderCompletedRowsWithoutDecisionMarkerUseStoredAnalysisCompletionTime() throws Exception {
        var current = snapshot(ExternalContractJobStatus.COMPLETED, ExternalContractDecisionStatus.REGISTERED);
        var older = new ContractJobSnapshot(
                current.jobId(),
                current.userId(),
                current.propertyId(),
                current.status(),
                current.documents(),
                current.createdAt(),
                current.updatedAt(),
                current.expiresAt(),
                current.committedAt(),
                current.completedAt());
        given(contractJobUseCase.getJob(1L, UPLOAD_ID.toString())).willReturn(older);
        mvc.perform(get("/v1/contract-uploads/{id}", UPLOAD_ID).header(HttpHeaders.AUTHORIZATION, "Bearer access"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.completedAt").value(NOW.toString()));
        assertThat(older.documents().getFirst().updatedAt()).isAfter(older.completedAt());
    }

    @Test
    void submitWithoutHeaderUsesStableKeyAndPreservesFileVersions() throws Exception {
        given(contractJobUseCase.submit(eq(1L), eq(UPLOAD_ID.toString()), any(), any()))
                .willReturn(snapshot(ExternalContractJobStatus.PROCESSING, ExternalContractDecisionStatus.PENDING));
        mvc.perform(post("/v1/contract-uploads/{id}/submit", UPLOAD_ID)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer access")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"files\":[{\"fileId\":\"" + FILE_ID + "\",\"versionId\":\"v1\"}]}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("SUBMITTED"));
        var command = ArgumentCaptor.forClass(CommitContractJobCommand.class);
        verify(contractJobUseCase)
                .submit(eq(1L), eq(UPLOAD_ID.toString()), eq("upload-submit-" + UPLOAD_ID), command.capture());
        assertThat(command.getValue().sources().getFirst().sourceId()).isEqualTo(FILE_ID.toString());
        assertThat(command.getValue().sources().getFirst().versionId()).isEqualTo("v1");
    }

    @Test
    void malformedFileMetadataDoesNotReachTheUseCase() throws Exception {
        for (String body : List.of(
                "{\"propertyId\":11,\"documents\":[{\"files\":[]}]}",
                "{\"propertyId\":11,\"documents\":[{\"files\":[null]}]}",
                createBody().replace("image/jpeg", "application/pdf"))) {
            mvc.perform(post("/v1/contract-uploads")
                            .header(HttpHeaders.AUTHORIZATION, "Bearer access")
                            .header("Idempotency-Key", "invalid")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(body))
                    .andExpect(status().isBadRequest());
        }
        verify(contractJobUseCase, never()).createPutJob(any(), any(), any());
    }

    @Test
    void refreshForwardsOwnershipAndReturnsPutHeaders() throws Exception {
        ContractUploadDescriptor descriptor = ContractUploadDescriptor.ofPut(
                URI.create("https://s3.example/original"), Map.of("if-none-match", "*"), NOW.plusSeconds(60));
        given(contractJobUseCase.refreshPutUploadDescriptor(1L, UPLOAD_ID.toString(), FILE_ID.toString()))
                .willReturn(descriptor);

        mvc.perform(post("/v1/contract-uploads/{job}/files/{file}/upload-descriptor", UPLOAD_ID, FILE_ID)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer access"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.method").value("PUT"))
                .andExpect(jsonPath("$.headers.if-none-match").value("*"))
                .andExpect(jsonPath("$.url").value("https://s3.example/original"))
                .andExpect(jsonPath("$.expiresAt").value(NOW.plusSeconds(60).toString()))
                .andExpect(jsonPath("$.fields").doesNotExist());
        verify(contractJobUseCase).refreshPutUploadDescriptor(1L, UPLOAD_ID.toString(), FILE_ID.toString());
    }

    @Test
    void completionForwardsOwnedIdsAndSerializesTheVerifiedVersion() throws Exception {
        given(contractJobUseCase.completeUpload(1L, UPLOAD_ID.toString(), FILE_ID.toString()))
                .willReturn(ContractUploadCompletionResponse.of(FILE_ID.toString(), "pinned-v1"));
        mvc.perform(post("/v1/contract-uploads/{job}/files/{file}/complete", UPLOAD_ID, FILE_ID)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer access"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.fileId").value(FILE_ID.toString()))
                .andExpect(jsonPath("$.versionId").value("pinned-v1"))
                .andExpect(jsonPath("$.objectKey").doesNotExist());
        verify(contractJobUseCase).completeUpload(1L, UPLOAD_ID.toString(), FILE_ID.toString());
        verify(contractJobUseCase, never()).submit(any(), any(), any(), any());
    }

    @Test
    void decisionCompletionTimeRemainsFixedWhenStoredFilesAndDocumentChange() throws Exception {
        // 파일 승격과 이후 문서 수정은 completedAt을 옮기지 않고, 문서 updatedAt으로 추정하지도 않는다(docs/CONTRACTS.md).
        Instant decisionAt = NOW.plusSeconds(90);
        given(contractJobUseCase.getJob(1L, UPLOAD_ID.toString()))
                .willReturn(
                        registered(ExternalContractStoredDocumentStatus.STORING, decisionAt),
                        registered(ExternalContractStoredDocumentStatus.ACTIVE, decisionAt.plusSeconds(600)));

        for (int read = 0; read < 2; read++) {
            mvc.perform(get("/v1/contract-uploads/{id}", UPLOAD_ID).header(HttpHeaders.AUTHORIZATION, "Bearer access"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.status").value("COMPLETED"))
                    .andExpect(jsonPath("$.completedAt").value(decisionAt.toString()));
        }
    }

    @Test
    void explicitListScopeAndPagingReachTheUseCase() throws Exception {
        given(contractJobUseCase.getJobs(1L, ContractJobListScope.RECENT, 2, 5))
                .willReturn(new ContractJobPage(List.of(), true));
        mvc.perform(get("/v1/contract-uploads?scope=RECENT&page=2&size=5")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer access"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.page").value(2))
                .andExpect(jsonPath("$.size").value(5))
                .andExpect(jsonPath("$.hasNext").value(true));
        verify(contractJobUseCase).getJobs(1L, ContractJobListScope.RECENT, 2, 5);
    }

    private String createBody() {
        return "{\"propertyId\":11,\"documents\":[{\"files\":[{\"fileIndex\":0,\"contentType\":\"image/jpeg\",\"contentLength\":10,\"checksumSha256\":\""
                + CHECKSUM + "\"}]}]}";
    }

    private ContractJobSnapshot snapshot(ExternalContractJobStatus status, ExternalContractDecisionStatus decision) {
        var source = new ContractSourceSnapshot(
                FILE_ID.toString(),
                0,
                ExternalContractSourceStatus.AWAITING_UPLOAD,
                "image/jpeg",
                10,
                CHECKSUM,
                "contracts/users/1/originals/private-upload.png",
                "sensitive-original-version");
        var document = new ContractDocumentSnapshot(
                DOCUMENT_ID.toString(),
                0,
                status == ExternalContractJobStatus.UPLOADING
                        ? ExternalContractAnalysisStatus.UPLOADING
                        : ExternalContractAnalysisStatus.REVIEW_REQUIRED,
                null,
                decision,
                null,
                null,
                new ContractReviewState(
                        ExternalContractStoredDocumentStatus.ACTIVE,
                        decision == ExternalContractDecisionStatus.REGISTERED ? 91L : null,
                        1,
                        0),
                List.of(source),
                NOW,
                decision == ExternalContractDecisionStatus.REGISTERED ? NOW.plusSeconds(90) : NOW);
        return new ContractJobSnapshot(
                UPLOAD_ID.toString(),
                1L,
                11L,
                status,
                List.of(document),
                NOW,
                NOW,
                NOW.plusSeconds(300),
                status == ExternalContractJobStatus.UPLOADING ? null : NOW,
                status == ExternalContractJobStatus.COMPLETED ? NOW : null,
                decision == ExternalContractDecisionStatus.REGISTERED ? NOW.plusSeconds(90) : null);
    }

    private ContractJobSnapshot registered(ExternalContractStoredDocumentStatus stored, Instant documentUpdatedAt) {
        var job = snapshot(ExternalContractJobStatus.COMPLETED, ExternalContractDecisionStatus.REGISTERED);
        var document = job.documents().getFirst();
        var changed = new ContractDocumentSnapshot(
                document.documentId(),
                document.documentIndex(),
                document.analysisStatus(),
                document.analysisStage(),
                document.decisionStatus(),
                document.error(),
                document.retryAvailableAt(),
                new ContractReviewState(stored, 91L, 1, 0),
                document.sources(),
                document.createdAt(),
                documentUpdatedAt);
        // 결정 완료 시각은 이후 저장·문서 수정과 무관하게 유지한다.
        return new ContractJobSnapshot(
                job.jobId(),
                job.userId(),
                job.propertyId(),
                job.status(),
                List.of(changed),
                job.createdAt(),
                job.updatedAt(),
                job.expiresAt(),
                job.committedAt(),
                job.completedAt(),
                job.decisionCompletedAt());
    }

    private ContractJobSnapshot pendingManualReview(ContractReviewState review) {
        var job = snapshot(ExternalContractJobStatus.COMPLETED, ExternalContractDecisionStatus.PENDING);
        var document = job.documents().getFirst();
        var waiting = new ContractDocumentSnapshot(
                document.documentId(),
                document.documentIndex(),
                document.analysisStatus(),
                document.analysisStage(),
                document.decisionStatus(),
                null,
                null,
                review,
                document.sources(),
                document.createdAt(),
                document.updatedAt());
        return new ContractJobSnapshot(
                job.jobId(),
                job.userId(),
                job.propertyId(),
                job.status(),
                List.of(waiting),
                job.createdAt(),
                job.updatedAt(),
                job.expiresAt(),
                job.committedAt(),
                job.completedAt());
    }
}
