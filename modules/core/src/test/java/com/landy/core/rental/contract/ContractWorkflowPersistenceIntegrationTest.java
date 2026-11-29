package com.landy.core.rental.contract;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.net.URI;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.junit.jupiter.Testcontainers;

import com.landy.core.fixture.CoreIntegrationTestApplication;
import com.landy.core.fixture.SharedPostgres;
import com.landy.core.notification.implementation.send.PushGateway;
import com.landy.core.rental.contract.application.ContractJobService;
import com.landy.core.rental.contract.application.ContractSourceVerifier;
import com.landy.core.rental.contract.application.ContractStoredDocumentService;
import com.landy.core.rental.contract.domain.entity.ContractCapacityGate;
import com.landy.core.rental.contract.infra.persistence.ContractCapacityGateRepository;
import com.landy.core.rental.contract.infra.s3.ContractPutUploadDescriptorIssuer;
import com.landy.core.rental.contract.infra.s3.ContractStoredDocumentPurger;
import com.landy.core.rental.property.domain.entity.Property;
import com.landy.core.rental.property.infra.persistence.PropertyRepository;
import com.landy.core.usage.domain.type.UsageFeature;
import com.landy.core.usage.implementation.UsageAllowanceManager;
import com.landy.core.user.domain.entity.User;
import com.landy.core.user.domain.type.OAuthProvider;
import com.landy.core.user.domain.type.UserStatus;
import com.landy.core.user.infra.persistence.UserRepository;
import com.landy.usecases.global.exception.BusinessException;
import com.landy.usecases.global.exception.ErrorCode;
import com.landy.usecases.rental.contract.application.ContractJobListScope;
import com.landy.usecases.rental.contract.application.dto.CommitContractJobCommand;
import com.landy.usecases.rental.contract.application.dto.CommitContractSourceCommand;
import com.landy.usecases.rental.contract.application.dto.ContractJobCreationResult;
import com.landy.usecases.rental.contract.application.dto.ContractUploadCompletionResponse;
import com.landy.usecases.rental.contract.application.dto.ContractUploadDescriptor;
import com.landy.usecases.rental.contract.application.dto.CreateContractDocumentCommand;
import com.landy.usecases.rental.contract.application.dto.CreateContractJobCommand;
import com.landy.usecases.rental.contract.application.dto.CreateContractSourceCommand;
import com.landy.usecases.rental.contract.application.readmodel.ContractJobSnapshot;
import com.landy.usecases.rental.contract.application.readmodel.ContractSourceSnapshot;
import com.landy.usecases.rental.contract.application.type.ExternalContractAnalysisStatus;
import com.landy.usecases.rental.contract.application.type.ExternalContractDecisionStatus;

/**
 * 업로드·제출의 저장 결과와 멱등 재생·소유권 경계를 HTTP 없이 실제 업무·DB에서 검사한다.
 * 관리자 검수 등록·반려와 그 결과 알림·파일 작업은 landy-admin이 같은 방식으로 검증한다.
 */
@SpringBootTest(
        classes = CoreIntegrationTestApplication.class,
        webEnvironment = SpringBootTest.WebEnvironment.NONE,
        properties = {
            "spring.config.import=classpath:landy-runtime.yml,classpath:landy-test.yml",
            "spring.flyway.enabled=true",
            "spring.jpa.hibernate.ddl-auto=validate"
        })
@ActiveProfiles({"test", "core-integration-test"})
@Testcontainers(disabledWithoutDocker = true)
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class ContractWorkflowPersistenceIntegrationTest {

    static final SharedPostgres.Database POSTGRES = SharedPostgres.newDatabase();

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
        registry.add("spring.datasource.driver-class-name", () -> "org.postgresql.Driver");
    }

    @Autowired
    private UserRepository users;

    @Autowired
    private PropertyRepository properties;

    @Autowired
    private ContractCapacityGateRepository gates;

    @Autowired
    private ContractJobService contractJobService;

    @Autowired
    private ContractStoredDocumentService contractStoredDocumentService;

    @Autowired
    private JdbcTemplate jdbc;

    @MockitoBean
    private PushGateway pushGateway;

    @MockitoBean
    private ContractPutUploadDescriptorIssuer contractPutUploadDescriptorIssuer;

    @MockitoBean
    private ContractSourceVerifier sourceVerifier;

    @MockitoBean
    private ContractStoredDocumentPurger contractStoredDocumentPurger;

    @Autowired
    private UsageAllowanceManager usageAllowances;

    @Autowired
    private PlatformTransactionManager transactionManager;

    private Long userId;
    private Long propertyId;

    @BeforeEach
    void setup() {
        User user = createUser();
        userId = user.getUserId();
        propertyId = properties
                .save(Property.builder().userId(userId).name("계약서 검수 건물").build())
                .getPropertyId();
        if (!gates.existsById(ContractCapacityGate.SINGLETON_ID)) {
            jdbc.update(
                    "insert into contract_capacity_gate (capacity_gate_id, row_version, created_at, updated_at) values (1, 0, current_timestamp, current_timestamp)");
        }
        ContractUploadDescriptor putDescriptor = ContractUploadDescriptor.ofPut(
                URI.create("https://storage.example/original"),
                Map.of("if-none-match", "*"),
                Instant.now().plusSeconds(600));
        when(contractPutUploadDescriptorIssuer.issue(anyString(), anyString(), anyLong(), anyString(), any()))
                .thenReturn(putDescriptor);
    }

    @Test
    void putSubmitEntersManualReviewWithoutStartingOcr() {
        ContractJobCreationResult created = createUpload("create-" + UUID.randomUUID());
        ContractJobSnapshot job = created.job();
        String sourceId = job.documents().getFirst().sources().getFirst().sourceId();
        assertThat(created.uploadDescriptors().get(sourceId).method()).isEqualTo("PUT");
        ContractJobSnapshot committed =
                contractJobService.submit(userId, job.jobId(), "commit-" + job.jobId(), commit(sourceId, "v1"));
        assertThat(committed.documents().getFirst().decisionStatus()).isEqualTo(ExternalContractDecisionStatus.PENDING);
        ContractJobSnapshot submitted = contractJobService.getJob(userId, job.jobId());
        assertThat(submitted.documents().getFirst().analysisStatus())
                .isEqualTo(ExternalContractAnalysisStatus.REVIEW_REQUIRED);
        assertThat(submitted.documents().getFirst().sources().getFirst().sourceId())
                .isEqualTo(sourceId);
        assertThat(count("contract_ocr_attempts", "job_public_id", job.jobId())).isZero();
        assertThat(count("contract_ocr_analyses", "user_id", userId)).isZero();
        assertThat(contractJobService
                        .getJobs(userId, ContractJobListScope.ACTIVE, 1, 20)
                        .items())
                .extracting(ContractJobSnapshot::jobId)
                .contains(job.jobId());
    }

    @Test
    void putCreationReplaysTheSameResourceAndEnforcesOwnerBoundary() {
        String key = "create-replay-" + UUID.randomUUID();
        ContractJobCreationResult original = createUpload(key);
        String sourceId =
                original.job().documents().getFirst().sources().getFirst().sourceId();
        ContractUploadDescriptor originalDescriptor =
                original.uploadDescriptors().get(sourceId);
        assertThat(originalDescriptor.method()).isEqualTo("PUT");
        assertThat(originalDescriptor.headers()).containsEntry("if-none-match", "*");
        ContractJobCreationResult replayed = contractJobService.createPutJob(userId, key, creationCommand());
        assertThat(replayed.job().jobId()).isEqualTo(original.job().jobId());
        ContractUploadDescriptor putDescriptor = replayed.uploadDescriptors().get(sourceId);
        assertThat(putDescriptor.method()).isEqualTo("PUT");
        assertThat(putDescriptor.headers()).containsEntry("if-none-match", "*");
        Long otherUserId = createUser().getUserId();
        assertThatThrownBy(() ->
                        contractJobService.getJob(otherUserId, original.job().jobId()))
                .isInstanceOf(BusinessException.class)
                .extracting("errorCode")
                .isEqualTo(ErrorCode.CONTRACT_OCR_JOB_NOT_FOUND);
    }

    @Test
    void completionRecoversOwnedVersionAndSubmitPinsItOnceOutsideTheStorageTransaction() {
        ContractJobCreationResult created =
                contractJobService.createPutJob(userId, "put-recovery-" + UUID.randomUUID(), creationCommand());
        String uploadId = created.job().jobId();
        String fileId =
                created.job().documents().getFirst().sources().getFirst().sourceId();
        UUID sourcePublicId = UUID.fromString(fileId);
        String objectKey = jdbc.queryForObject(
                "select object_key from contract_sources where source_public_id = ?", String.class, sourcePublicId);
        String recoveredVersion = "recovered-put-version";
        when(sourceVerifier.verifyUploaded(any())).thenAnswer(invocation -> {
            assertThat(TransactionSynchronizationManager.isActualTransactionActive())
                    .isFalse();
            ContractSourceSnapshot source = invocation.getArgument(0);
            assertThat(source.sourceId()).isEqualTo(fileId);
            assertThat(source.objectKey()).isEqualTo(objectKey);
            return recoveredVersion;
        });
        CommitContractJobCommand submission = commit(fileId, recoveredVersion);
        Long otherUserId = createUser().getUserId();
        assertThatThrownBy(() -> contractJobService.completeUpload(otherUserId, uploadId, fileId))
                .isInstanceOf(BusinessException.class)
                .extracting("errorCode")
                .isEqualTo(ErrorCode.CONTRACT_OCR_JOB_NOT_FOUND);
        assertThatThrownBy(() -> contractJobService.submit(otherUserId, uploadId, null, submission))
                .isInstanceOf(BusinessException.class)
                .extracting("errorCode")
                .isEqualTo(ErrorCode.CONTRACT_OCR_JOB_NOT_FOUND);
        verify(sourceVerifier, never()).verifyUploaded(any());
        verify(sourceVerifier, never()).verifyAll(any(), any());
        for (int retry = 0; retry < 2; retry++) {
            ContractUploadCompletionResponse completion = contractJobService.completeUpload(userId, uploadId, fileId);
            assertThat(completion.fileId()).isEqualTo(fileId);
            assertThat(completion.versionId()).isEqualTo(recoveredVersion);
        }
        String versionBeforeSubmit = jdbc.queryForObject(
                "select object_version_id from contract_sources where source_public_id = ?",
                String.class,
                sourcePublicId);
        assertThat(versionBeforeSubmit).isNull();
        assertThat(contractJobService.getJob(userId, uploadId).committedAt()).isNull();
        Map<String, String> verifiedVersions = Map.of(fileId, recoveredVersion);
        doAnswer(invocation -> {
                    assertThat(TransactionSynchronizationManager.isActualTransactionActive())
                            .isFalse();
                    ContractJobSnapshot job = invocation.getArgument(0);
                    assertThat(job.jobId()).isEqualTo(uploadId);
                    Map<String, String> versions = invocation.getArgument(1);
                    assertThat(versions).isEqualTo(verifiedVersions);
                    return null;
                })
                .when(sourceVerifier)
                .verifyAll(any(), eq(verifiedVersions));
        for (int retry = 0; retry < 2; retry++) {
            ContractJobSnapshot submitted =
                    contractJobService.submit(userId, uploadId, "submit-" + uploadId, submission);
            assertThat(submitted.documents().getFirst().decisionStatus())
                    .isEqualTo(ExternalContractDecisionStatus.PENDING);
            assertThat(submitted.documents().getFirst().analysisStatus())
                    .isEqualTo(ExternalContractAnalysisStatus.REVIEW_REQUIRED);
        }
        String pinnedVersion = jdbc.queryForObject(
                "select object_version_id from contract_sources where source_public_id = ?",
                String.class,
                sourcePublicId);
        assertThat(pinnedVersion).isEqualTo(recoveredVersion);
        verify(sourceVerifier, times(2)).verifyUploaded(any());
        verify(sourceVerifier).verifyAll(any(), eq(verifiedVersions));
    }

    @Test
    void oneContractWithTwoImagesReservesOnlyOneAndSubmitReplayDoesNotReserveAgain() {
        CreateContractDocumentCommand document = new CreateContractDocumentCommand(List.of(
                new CreateContractSourceCommand(0, "image/jpeg", 100, "A".repeat(43) + "="),
                new CreateContractSourceCommand(1, "image/jpeg", 100, "A".repeat(43) + "=")));
        ContractJobCreationResult upload = contractJobService.createPutJob(
                userId, "quota-two-images", new CreateContractJobCommand(propertyId, List.of(document)));
        assertThat(usageAllowances.read(userId).contractRegistration().remaining())
                .isEqualTo(5);
        List<CommitContractSourceCommand> sources = upload.job().documents().getFirst().sources().stream()
                .map(source -> new CommitContractSourceCommand(source.sourceId(), "version1"))
                .toList();
        CommitContractJobCommand command = new CommitContractJobCommand(sources);
        contractJobService.submit(userId, upload.job().jobId(), "quota-submit", command);
        contractJobService.submit(userId, upload.job().jobId(), "quota-submit", command);
        assertThat(usageAllowances.read(userId).contractRegistration().remaining())
                .isEqualTo(4);
        assertThat(usageAllowances.read(userId).contractRegistration().reserved())
                .isEqualTo(1);
    }

    @Test
    void quotaExhaustionDuringSubmitRollsBackSubmissionAndPreservesUploadedFiles() {
        ContractJobCreationResult upload = createUpload("quota-race-upload");
        usageAllowances.read(userId);
        jdbc.update("UPDATE usage_allowances SET contract_remaining=0 WHERE user_id=?", userId);
        String sourceId =
                upload.job().documents().getFirst().sources().getFirst().sourceId();
        assertThatThrownBy(() -> contractJobService.submit(
                        userId, upload.job().jobId(), "quota-failed-submit", commit(sourceId, "version1")))
                .isInstanceOf(BusinessException.class)
                .extracting("errorCode")
                .isEqualTo(ErrorCode.USAGE_ALLOWANCE_EXHAUSTED);
        assertThat(contractJobService.getJob(userId, upload.job().jobId()).committedAt())
                .isNull();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM usage_reservations WHERE user_id=?", Long.class, userId))
                .isZero();
        assertThat(jdbc.queryForObject(
                        "SELECT COUNT(*) FROM contract_sources WHERE job_public_id=?",
                        Long.class,
                        UUID.fromString(upload.job().jobId())))
                .isEqualTo(1);
    }

    @Test
    void concurrentRequestsCannotReserveTheSameLastFreeAllowance() throws Exception {
        usageAllowances.read(userId);
        jdbc.update("UPDATE usage_allowances SET contract_remaining=1 WHERE user_id=?", userId);
        CountDownLatch start = new CountDownLatch(1);
        try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            var first = executor.submit(() -> reserveLastContract(start, "contract-a"));
            var second = executor.submit(() -> reserveLastContract(start, "contract-b"));
            start.countDown();
            assertThat(List.of(first.get(10, TimeUnit.SECONDS), second.get(10, TimeUnit.SECONDS)))
                    .containsExactlyInAnyOrder(true, false);
        }
        assertThat(usageAllowances.read(userId).contractRegistration().remaining())
                .isZero();
        assertThat(usageAllowances.read(userId).contractRegistration().reserved())
                .isEqualTo(1);
    }

    @Test
    void manualProBypassesBothAllowancesWithoutDiscardingTheirBalances() {
        jdbc.update("""
                INSERT INTO subscription_grants (user_id, entitlement_key, starts_at, permanent,
                    created_by_kind, created_by_operator, reason, request_key)
                VALUES (?, 'PRO', CURRENT_TIMESTAMP - INTERVAL '1 day', true,
                    'DB_OPERATOR', 'usage-test', '사용량 테스트', ?)
                """, userId, UUID.randomUUID().toString());
        TransactionTemplate transaction = new TransactionTemplate(transactionManager);
        transaction.executeWithoutResult(status -> {
            usageAllowances.reserve(userId, UsageFeature.ALIMTALK, "pro-alimtalk");
            usageAllowances.reserve(userId, UsageFeature.CONTRACT_REGISTRATION, "pro-contract");
            usageAllowances.settle(userId, UsageFeature.ALIMTALK, "pro-alimtalk", true);
            usageAllowances.settle(userId, UsageFeature.CONTRACT_REGISTRATION, "pro-contract", true);
        });
        assertThat(usageAllowances.read(userId).alimtalk().unlimited()).isTrue();
        assertThat(usageAllowances.read(userId).alimtalk().remaining()).isZero();
        assertThat(usageAllowances.read(userId).contractRegistration().remaining())
                .isEqualTo(5);
        assertThat(usageAllowances.read(userId).contractRegistration().reserved())
                .isZero();
    }

    /** 실제 PostgreSQL 사용자 잠금을 같은 core 컨텍스트에서 경쟁시킨다. */
    private boolean reserveLastContract(CountDownLatch start, String resource) throws InterruptedException {
        if (!start.await(5, TimeUnit.SECONDS)) throw new IllegalStateException("start timeout");
        TransactionTemplate transaction = new TransactionTemplate(transactionManager);
        try {
            transaction.executeWithoutResult(
                    status -> usageAllowances.reserve(userId, UsageFeature.CONTRACT_REGISTRATION, resource));
            return true;
        } catch (BusinessException exception) {
            if (exception.getErrorCode() != ErrorCode.USAGE_ALLOWANCE_EXHAUSTED) throw exception;
            return false;
        }
    }

    private ContractJobCreationResult createUpload(String key) {
        return contractJobService.createPutJob(userId, key, creationCommand());
    }

    @Test
    void storedDocumentDeletionErasesOrphanAnalysisWithoutWorkflowDocument() {
        UUID documentId = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO contract_stored_documents
                    (document_public_id, user_id, property_id, s3_prefix, status, created_at, updated_at)
                VALUES (?, ?, ?, ?, 'ACTIVE', current_timestamp, current_timestamp)
                """, documentId, userId, propertyId, "stored/users/" + userId + "/documents/" + documentId + "/");
        jdbc.update("""
                INSERT INTO contract_ocr_analyses
                    (analysis_public_id, document_public_id, user_id, requested_by, status, requested_at,
                     deadline_at, source_payload_json, result_json, created_at, updated_at)
                VALUES (?, ?, ?, 1, 'SUCCEEDED', current_timestamp, current_timestamp,
                        '{"phone":"01012345678"}', '{"name":"임차인"}', current_timestamp, current_timestamp)
                """, UUID.randomUUID(), documentId, userId);

        contractStoredDocumentService.delete(userId, documentId);

        assertThat(jdbc.queryForMap(
                        "SELECT source_payload_json, result_json, deleted_at IS NOT NULL AS erased"
                                + " FROM contract_ocr_analyses WHERE document_public_id = ?",
                        documentId))
                .containsEntry("source_payload_json", "{}")
                .containsEntry("result_json", null)
                .containsEntry("erased", true);
        assertThat(jdbc.queryForObject(
                        "SELECT COUNT(*) FROM contract_documents WHERE document_public_id = ?", Long.class, documentId))
                .isZero();
    }

    private CreateContractJobCommand creationCommand() {
        CreateContractSourceCommand source =
                new CreateContractSourceCommand(0, "image/jpeg", 100, "A".repeat(43) + "=");
        CreateContractDocumentCommand document = new CreateContractDocumentCommand(List.of(source));
        return new CreateContractJobCommand(propertyId, List.of(document));
    }

    private CommitContractJobCommand commit(String sourceId, String versionId) {
        CommitContractSourceCommand source = new CommitContractSourceCommand(sourceId, versionId);
        return new CommitContractJobCommand(List.of(source));
    }

    private User createUser() {
        User user = User.builder()
                .email(UUID.randomUUID() + "@example.com")
                .provider(OAuthProvider.GOOGLE)
                .userStatus(UserStatus.VERIFIED)
                .build();
        return users.saveAndFlush(user);
    }

    private int count(String table, String column, Object value) {
        Object parameter = value instanceof String ? UUID.fromString(value.toString()) : value;
        return jdbc.queryForObject(
                "select count(*) from " + table + " where " + column + " = ?", Integer.class, parameter);
    }
}
