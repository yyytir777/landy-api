package com.landy.admin.implementation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.after;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.net.URI;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.util.AopTestUtils;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.testcontainers.junit.jupiter.Testcontainers;

import tools.jackson.databind.json.JsonMapper;

import com.landy.admin.AdminCoreContractApplication;
import com.landy.admin.application.AdminContractDocumentService;
import com.landy.admin.application.dto.AdminContractDocumentDecisionResponse;
import com.landy.admin.application.dto.AdminContractRegistrationResult;
import com.landy.admin.application.dto.AdminDispatchMessage;
import com.landy.admin.application.dto.AdminPushSendResult;
import com.landy.admin.application.dto.AdminRejectContractDocumentCommand;
import com.landy.admin.infra.fcm.AdminFcmClient;
import com.landy.contractocr.application.ContractOcrAnalysisService;
import com.landy.contractocr.application.ContractOcrRecoveryService;
import com.landy.contractocr.application.dto.ContractOcrDraftArtifact;
import com.landy.contractocr.application.dto.ContractOcrDraftValues;
import com.landy.contractocr.application.dto.ContractOcrPreparedDraftArtifact;
import com.landy.contractocr.domain.entity.ContractOcrArtifactReference;
import com.landy.contractocr.implementation.ContractOcrJobResultNotifier;
import com.landy.contractocr.implementation.ContractOcrJobResultRecorder;
import com.landy.contractocr.infra.s3.ContractOcrDraftArtifactWriter;
import com.landy.contractocr.infra.s3.ContractOcrPrefixPurger;
import com.landy.contractocr.infra.s3.ContractOcrRetentionTagger;
import com.landy.core.fixture.FirebaseTestConfiguration;
import com.landy.core.fixture.SharedPostgres;
import com.landy.core.notification.domain.entity.FcmToken;
import com.landy.core.notification.domain.type.NotificationDeliveryStatus;
import com.landy.core.notification.domain.type.Platform;
import com.landy.core.notification.implementation.send.PushGateway;
import com.landy.core.notification.infra.persistence.FcmTokenRepository;
import com.landy.core.rental.contract.application.ContractJobService;
import com.landy.core.rental.contract.application.ContractSourceVerifier;
import com.landy.core.rental.contract.domain.entity.ContractCapacityGate;
import com.landy.core.rental.contract.implementation.ContractJobResultNotifier;
import com.landy.core.rental.contract.infra.persistence.ContractCapacityGateRepository;
import com.landy.core.rental.contract.infra.persistence.ContractDocumentRepository;
import com.landy.core.rental.contract.infra.s3.ContractArtifactRetentionTagger;
import com.landy.core.rental.contract.infra.s3.ContractPutUploadDescriptorIssuer;
import com.landy.core.rental.contract.infra.s3.ContractStoredDocumentPurger;
import com.landy.core.rental.property.domain.entity.Property;
import com.landy.core.rental.property.infra.persistence.PropertyRepository;
import com.landy.core.user.domain.entity.User;
import com.landy.core.user.domain.type.OAuthProvider;
import com.landy.core.user.domain.type.UserStatus;
import com.landy.core.user.infra.persistence.UserRepository;
import com.landy.usecases.rental.contract.application.dto.CommitContractJobCommand;
import com.landy.usecases.rental.contract.application.dto.CommitContractSourceCommand;
import com.landy.usecases.rental.contract.application.dto.ContractJobCreationResult;
import com.landy.usecases.rental.contract.application.dto.ContractUploadDescriptor;
import com.landy.usecases.rental.contract.application.dto.CreateContractDocumentCommand;
import com.landy.usecases.rental.contract.application.dto.CreateContractJobCommand;
import com.landy.usecases.rental.contract.application.dto.CreateContractSourceCommand;
import com.landy.usecases.rental.contract.application.readmodel.ContractJobSnapshot;
import com.landy.usecases.rental.contract.application.type.ExternalContractAnalysisStatus;
import com.landy.usecases.rental.contract.application.type.ExternalContractDecisionStatus;

/**
 * 관리자 검수 등록·반려가 사용자 앱이 제출한 문서에 대해 결정·영수증·알림·파일 작업을 한 번만 확정하고, 그 결과를 사용자 앱이 같은
 * 행으로 읽는지 실제 PostgreSQL과 사용자 경로 업무 빈으로 대조한다. 사용자 업로드·제출은 사용자 경로로 만든다.
 *
 * <p>관리자 등록은 관리자·contract-ocr 소유 코드만 거친다. 결과 알림 즉시 발송은 관리자 FCM 어댑터로 나가고 사용자 경로의 발송기는
 * 호출되지 않는다. 보존·삭제 작업은 contract-ocr 회수가 처리하며 저장소 호출만 대역으로 바꾼다.
 */
@SpringBootTest(
        classes = AdminCoreContractApplication.class,
        properties = {"spring.flyway.enabled=true", "spring.jpa.hibernate.ddl-auto=validate"})
@Import(FirebaseTestConfiguration.class)
@Testcontainers(disabledWithoutDocker = true)
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class AdminContractReviewCoreContractTest {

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
    private AdminContractManualRegistration adminContractManualRegistration;

    @Autowired
    private AdminContractDecisionRecorder adminContractDecisionRecorder;

    @Autowired
    private ContractOcrAnalysisService contractOcrAnalysisService;

    @Autowired
    private ContractOcrRecoveryService contractOcrRecoveryService;

    @Autowired
    private AdminUserDeletionWriter adminUserDeletionWriter;

    @Autowired
    private AdminContractDocumentService adminContractDocumentService;

    @Autowired
    private ContractDocumentRepository contractDocumentRepository;

    @Autowired
    private ContractJobResultNotifier coreResultNotifier;

    @Autowired
    private ContractOcrJobResultNotifier contractOcrResultNotifier;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private FcmTokenRepository fcmTokenRepository;

    // 사용자 경로의 발송기는 계약서 결과를 더 이상 보내지 않는다. 호출되면 경계가 무너진 것이다.
    @MockitoBean
    private PushGateway pushGateway;

    @MockitoBean
    private AdminFcmClient adminFcmClient;

    @MockitoBean
    private ContractPutUploadDescriptorIssuer contractPutUploadDescriptorIssuer;

    @MockitoBean
    private ContractSourceVerifier sourceVerifier;

    // 사용자 제출의 원본 보존을 사용자 경로 회수가 처리하므로 그쪽 저장소 호출도 대역으로 둔다.
    @MockitoBean
    private ContractArtifactRetentionTagger coreRetentionTagger;

    @MockitoBean
    private ContractStoredDocumentPurger corePurger;

    @MockitoBean
    private ContractOcrDraftArtifactWriter draftWriter;

    // S3 태깅만 성공으로 대체해 커밋 뒤 보존 처리가 관리자 등록의 보관 행을 실제로 활성화하는지 본다.
    @MockitoBean
    private ContractOcrRetentionTagger retentionTagger;

    // prefix 삭제는 외부 저장소 실패처럼 끝내 반복 반려가 대기 중인 삭제 작업을 다시 쓰는 경로를 결정적으로 만든다.
    @MockitoBean
    private ContractOcrPrefixPurger purger;

    @MockitoSpyBean
    private AdminContractResultNotificationAppender adminContractResultNotificationAppender;

    @MockitoSpyBean
    private AdminNotificationOutboxDispatcher adminNotificationOutboxDispatcher;

    @MockitoSpyBean
    private ContractOcrJobResultRecorder contractOcrJobResultRecorder;

    private final JsonMapper json = JsonMapper.builder().build();
    private Long adminUserId;
    private Long userId;
    private Long propertyId;

    @BeforeEach
    void setup() {
        User user = createUser();
        userId = user.getUserId();
        // 결정 작업은 역할을 보지 않고 관리자 ID를 감사 로그에만 남기므로 일반 사용자 행이면 충분하다.
        adminUserId = createUser().getUserId();
        propertyId = properties
                .save(Property.builder().userId(userId).name("계약서 검수 건물").build())
                .getPropertyId();
        if (!gates.existsById(ContractCapacityGate.SINGLETON_ID)) {
            jdbc.update(
                    "insert into contract_capacity_gate (capacity_gate_id, row_version, created_at, updated_at) values (1, 0, current_timestamp, current_timestamp)");
        }
        when(contractPutUploadDescriptorIssuer.issue(anyString(), anyString(), anyLong(), anyString(), any()))
                .thenReturn(ContractUploadDescriptor.ofPut(
                        URI.create("https://storage.example/upload"),
                        Map.of("if-none-match", "*"),
                        Instant.now().plusSeconds(600)));
        doThrow(new IllegalStateException("purge unavailable")).when(purger).purge(anyString());
        when(draftWriter.prepare(any()))
                .thenAnswer(call -> new ContractOcrPreparedDraftArtifact(
                        call.getArgument(0, ContractOcrDraftArtifact.class), new byte[] {1}, "test-checksum", "01"));
        when(draftWriter.write(anyString(), anyInt(), any()))
                .thenAnswer(call -> new ContractOcrArtifactReference(
                        call.getArgument(0) + "/draft.json", "draft-v1", "test-checksum"));
    }

    @Test
    void registrationCommitsOnceAndUserReadsTheSameTenant() throws Exception {
        ContractJobSnapshot created = submitForReview("registration-" + UUID.randomUUID());
        UUID documentId = UUID.fromString(created.documents().getFirst().documentId());
        ContractOcrDraftValues values = registrationValues("호환 임차인");
        AdminContractRegistrationResult registration =
                adminContractManualRegistration.complete(adminUserId, documentId, values);
        assertThat(registration.tenantId()).isPositive();
        assertThat(registration.documentId()).isEqualTo(documentId);
        AdminContractRegistrationResult replayed =
                adminContractManualRegistration.complete(adminUserId, documentId, values);
        assertThat(replayed.tenantId()).isEqualTo(registration.tenantId());
        assertThat(count("tenants", "user_id", userId)).isEqualTo(1);
        assertThat(count("contract_tenant_registration_receipts", "user_id", userId))
                .isEqualTo(1);
        ContractJobSnapshot completed = contractJobService.getJob(userId, created.jobId());
        assertThat(completed.documents().getFirst().decisionStatus())
                .isEqualTo(ExternalContractDecisionStatus.REGISTERED);
        assertThat(completed.documents().getFirst().reviewState().linkedTenantId())
                .isEqualTo(registration.tenantId());
        assertThat(count("contract_ocr_analyses", "user_id", userId)).isZero();
        verify(dispatcherTarget(), timeout(5_000).times(1)).dispatchBatch(100);
        verify(pushGateway, never()).sendEach(anyList());
    }

    // 검수 확정과 등록 확정이 같은 행에 차례로 반영되고, 보존 작업은 contract-ocr 회수가 활성화한다.
    @Test
    void manualDraftIsStagedWithTheRegistrationAndActivatedByTheSharedStorageProcess() throws Exception {
        ContractJobSnapshot created = submitForReview("staging-" + UUID.randomUUID());
        UUID documentId = UUID.fromString(created.documents().getFirst().documentId());
        String sourceKey = jdbc.queryForObject(
                "select object_key from contract_sources where document_public_id = ?", String.class, documentId);
        long submittedVersion = rowVersion(documentId);

        AdminContractRegistrationResult registration =
                adminContractManualRegistration.complete(adminUserId, documentId, registrationValues("보존 임차인"));

        Map<String, Object> document = jdbc.queryForMap(
                "select decision_status, tenant_id, draft_revision, warning_count, analysis_status"
                        + " from contract_documents where document_public_id = ?",
                documentId);
        assertThat(document)
                .containsEntry("decision_status", "REGISTERED")
                .containsEntry("tenant_id", registration.tenantId())
                .containsEntry("draft_revision", 1)
                .containsEntry("warning_count", 0)
                .containsEntry("analysis_status", "REVIEW_REQUIRED");
        // 검수 확정과 등록 결정은 지금처럼 각각의 변경으로 남는다.
        assertThat(rowVersion(documentId)).isGreaterThanOrEqualTo(submittedVersion + 2);
        String operationKey = "PROMOTE:DRAFT:" + documentId + ":1:test-checksum";
        String payload = jdbc.queryForObject(
                "select payload_json from contract_storage_outbox where operation_key = ? and deleted_at is null",
                String.class,
                operationKey);
        assertThat(payload).contains(sourceKey).contains("/draft.json");
        Map<String, Object> stored = jdbc.queryForMap(
                "select user_id, property_id, draft_revision, draft_key, draft_checksum_sha256"
                        + " from contract_stored_documents where document_public_id = ?",
                documentId);
        assertThat(stored)
                .containsEntry("user_id", userId)
                .containsEntry("property_id", propertyId)
                .containsEntry("draft_revision", 1)
                .containsEntry("draft_checksum_sha256", "test-checksum");
        assertThat((String) stored.get("draft_key")).endsWith("/draft.json");

        awaitStoredStatus(documentId, "ACTIVE");
        assertThat(jdbc.queryForObject(
                        "select stored_document_status from contract_documents where document_public_id = ?",
                        String.class,
                        documentId))
                .isEqualTo("ACTIVE");

        adminContractManualRegistration.complete(adminUserId, documentId, registrationValues("보존 임차인"));
        String draftPromotions = "select count(*) from contract_storage_outbox"
                + " where document_public_id = ? and operation_key like 'PROMOTE:DRAFT:%'";
        assertThat(jdbc.queryForObject(draftPromotions, Integer.class, documentId))
                .isEqualTo(1);
    }

    @Test
    void rejectionPreservesSourcesAndNotifiesOnceEvenWhenRepeated() {
        ContractJobSnapshot created = submitForReview("rejection-" + UUID.randomUUID());
        UUID jobId = UUID.fromString(created.jobId());
        UUID documentId = UUID.fromString(created.documents().getFirst().documentId());
        Timestamp submittedAt = documentUpdatedAt(documentId);
        UUID analysisId = insertAnalysis(documentId);

        adminContractDecisionRecorder.reject(documentId, "SOURCE_INVALID", true);
        adminContractDecisionRecorder.reject(documentId, "UNREADABLE", false);

        ContractJobSnapshot rejected = contractJobService.getJob(userId, created.jobId());
        assertThat(rejected.documents().getFirst().decisionStatus())
                .isEqualTo(ExternalContractDecisionStatus.DISCARDED);
        assertThat(rejected.documents().getFirst().analysisStatus())
                .isEqualTo(ExternalContractAnalysisStatus.FINAL_FAILED);
        assertThat(jdbc.queryForObject(
                        "select rejection_reason from contract_documents where document_public_id = ?",
                        String.class,
                        documentId))
                .isEqualTo("SOURCE_INVALID");
        assertThat(jdbc.queryForObject(
                        "select result_notification_suppressed from contract_documents where document_public_id = ?",
                        Boolean.class,
                        documentId))
                .isFalse();
        // 관리자 반려도 갱신 시각을 바꿔 완료 목록의 최근 변경 순서에 반영된다.
        assertThat(documentUpdatedAt(documentId)).isAfter(submittedAt);
        assertThat(count("tenants", "user_id", userId)).isZero();
        assertThat(count("notifications", "user_id", userId)).isEqualTo(1);
        assertThat(resultNotifiedAt(jobId)).isNotNull();
        assertSourcesPreserved(documentId);
        // 반려와 같은 트랜잭션에서 선택 분석의 결과·요청 정보를 비우고 삭제 표시한다.
        Map<String, Object> analysis = jdbc.queryForMap(
                "select result_json, source_payload_json, deleted_at, updated_at from contract_ocr_analyses"
                        + " where analysis_public_id = ?",
                analysisId);
        assertThat(analysis.get("result_json")).isNull();
        assertThat(analysis.get("source_payload_json").toString()).isEqualTo("{}");
        assertThat(analysis.get("deleted_at")).isNotNull().isEqualTo(analysis.get("updated_at"));
    }

    @Test
    void customRejectionMessageIsStoredAndSentOnceWithoutTheDefaultSummary() {
        registerActiveFcmToken();
        ContractJobSnapshot created = submitForReview("custom-rejection-" + UUID.randomUUID());
        UUID jobId = UUID.fromString(created.jobId());
        UUID documentId = UUID.fromString(created.documents().getFirst().documentId());

        adminContractDocumentService.reject(
                adminUserId,
                documentId,
                new AdminRejectContractDocumentCommand("UNREADABLE", true, "  서명 부분을 다시 촬영해 주세요.  "));
        adminContractDocumentService.reject(
                adminUserId, documentId, new AdminRejectContractDocumentCommand("EXPIRED", true, "다른 안내"));
        coreResultNotifier.reconcileUnnotified(100);
        contractOcrResultNotifier.reconcileUnnotified(100);

        assertThat(jdbc.queryForObject(
                        "select rejection_notification_message from contract_documents where document_public_id = ?",
                        String.class,
                        documentId))
                .isEqualTo("서명 부분을 다시 촬영해 주세요.");
        assertThat(contractDocumentRepository
                        .findByDocumentPublicIdAndDeletedAtIsNull(documentId)
                        .orElseThrow()
                        .getRejectionNotificationMessage())
                .isEqualTo("서명 부분을 다시 촬영해 주세요.");
        assertThat(count("notifications", "user_id", userId)).isEqualTo(1);
        assertThat(jdbc.queryForObject("select content from notifications where user_id = ?", String.class, userId))
                .isEqualTo("서명 부분을 다시 촬영해 주세요.");
        assertThat(jdbc.queryForObject(
                        "select payload_json from notification_outbox where user_id = ?", String.class, userId))
                .contains("서명 부분을 다시 촬영해 주세요.")
                .contains(documentId.toString())
                .doesNotContain("선명한 사진");
        assertThat(resultNotifiedAt(jobId)).isNotNull();
    }

    @Test
    void silentRejectionPreservesSourcesAndSettlesWithoutInboxOutboxOrPushEvenAfterRecovery() {
        registerActiveFcmToken();
        ContractJobSnapshot created = submitForReview("silent-rejection-" + UUID.randomUUID());
        UUID jobId = UUID.fromString(created.jobId());
        UUID documentId = UUID.fromString(created.documents().getFirst().documentId());
        UUID analysisId = insertAnalysis(documentId);

        adminContractDecisionRecorder.reject(documentId, "DUPLICATE", false);
        Timestamp completedAt = resultNotifiedAt(jobId);
        adminContractDecisionRecorder.reject(documentId, "UNREADABLE", true);
        coreResultNotifier.reconcileUnnotified(100);
        contractOcrResultNotifier.reconcileUnnotified(100);

        ContractJobSnapshot rejected = contractJobService.getJob(userId, created.jobId());
        assertThat(rejected.documents().getFirst().decisionStatus())
                .isEqualTo(ExternalContractDecisionStatus.DISCARDED);
        assertThat(rejected.documents().getFirst().analysisStatus())
                .isEqualTo(ExternalContractAnalysisStatus.FINAL_FAILED);
        assertThat(completedAt).isNotNull().isEqualTo(resultNotifiedAt(jobId));
        assertThat(jdbc.queryForMap(
                        "select rejection_reason, result_notification_suppressed from contract_documents where document_public_id = ?",
                        documentId))
                .containsEntry("rejection_reason", "DUPLICATE")
                .containsEntry("result_notification_suppressed", true);
        assertThat(count("tenants", "user_id", userId)).isZero();
        assertThat(count("notifications", "user_id", userId)).isZero();
        assertThat(count("notification_outbox", "user_id", userId)).isZero();
        assertSourcesPreserved(documentId);
        Map<String, Object> analysis = jdbc.queryForMap(
                "select result_json, source_payload_json, deleted_at from contract_ocr_analyses where analysis_public_id = ?",
                analysisId);
        assertThat(analysis.get("result_json")).isNull();
        assertThat(analysis.get("source_payload_json").toString()).isEqualTo("{}");
        assertThat(analysis.get("deleted_at")).isNotNull();
        verify(appenderTarget(), never()).append(eq(userId), anyString(), anyInt(), anyInt(), any(), any());
        verify(dispatcherTarget(), after(500).never()).dispatchBatch(anyInt());
        verify(pushGateway, never()).sendEach(anyList());
    }

    @ParameterizedTest
    @CsvSource({"false, false", "false, true", "true, false", "true, true"})
    void silentRejectionWithoutUploadReturnsSuccessAndKeepsTheCleanup(boolean softDeleted, boolean hasAnalysis) {
        registerActiveFcmToken();
        ContractJobSnapshot created = submitForReview("orphan-rejection-" + UUID.randomUUID());
        UUID jobId = UUID.fromString(created.jobId());
        UUID documentId = UUID.fromString(created.documents().getFirst().documentId());
        UUID analysisId = hasAnalysis ? insertAnalysis(documentId) : null;
        if (softDeleted) {
            jdbc.update("update contract_uploads set deleted_at = current_timestamp where job_public_id = ?", jobId);
        } else {
            jdbc.update("delete from contract_uploads where job_public_id = ?", jobId);
        }

        AdminContractDocumentDecisionResponse response = adminContractDocumentService.reject(
                adminUserId, documentId, new AdminRejectContractDocumentCommand("EXPIRED", false));
        AdminContractDocumentDecisionResponse replay = adminContractDocumentService.reject(
                adminUserId, documentId, new AdminRejectContractDocumentCommand("UNREADABLE", true));
        coreResultNotifier.reconcileUnnotified(100);
        contractOcrResultNotifier.reconcileUnnotified(100);

        assertThat(response)
                .isEqualTo(AdminContractDocumentDecisionResponse.of(documentId, "REJECTED", null, "COMPLETED"));
        assertThat(replay).isEqualTo(response);
        var rejected = contractDocumentRepository
                .findByDocumentPublicIdAndDeletedAtIsNull(documentId)
                .orElseThrow();
        assertThat(rejected.getDecisionStatus().name()).isEqualTo("DISCARDED");
        assertThat(rejected.getAnalysisStatus().name()).isEqualTo("FINAL_FAILED");
        assertThat(jdbc.queryForObject(
                        "select rejection_reason from contract_documents where document_public_id = ?",
                        String.class,
                        documentId))
                .isEqualTo("EXPIRED");
        assertThat(rejected.isResultNotificationSuppressed()).isTrue();
        assertThat(count("tenants", "user_id", userId)).isZero();
        assertThat(count("notifications", "user_id", userId)).isZero();
        assertThat(count("notification_outbox", "user_id", userId)).isZero();
        assertSourcesPreserved(documentId);
        if (hasAnalysis) {
            Map<String, Object> analysis = jdbc.queryForMap(
                    "select result_json, source_payload_json, deleted_at from contract_ocr_analyses where analysis_public_id = ?",
                    analysisId);
            assertThat(analysis.get("result_json")).isNull();
            assertThat(analysis.get("source_payload_json").toString()).isEqualTo("{}");
            assertThat(analysis.get("deleted_at")).isNotNull();
        } else {
            assertThat(count("contract_ocr_analyses", "document_public_id", documentId.toString()))
                    .isZero();
        }
        verify(appenderTarget(), never()).append(eq(userId), anyString(), anyInt(), anyInt(), any(), any());
        verify(dispatcherTarget(), after(500).never()).dispatchBatch(anyInt());
        verify(pushGateway, never()).sendEach(anyList());
    }

    @Test
    void normalReviewAndWithdrawalSucceedWhenOcrTablesAreUnavailable() throws Exception {
        List<String> ocrTables = List.of(
                "contract_ocr_analyses", "contract_ocr_attempts", "contract_ocr_action_outbox", "contract_ocr_outbox");
        // 표 자체를 다른 이름으로 옮겨 INSERT뿐 아니라 SELECT·UPDATE 접근도 실패하게 한다.
        ocrTables.forEach(table -> jdbc.execute("alter table " + table + " rename to " + table + "_unavailable"));
        try {
            ContractJobSnapshot registrationUpload = submitForReview("no-ocr-registration-" + UUID.randomUUID());
            UUID registrationId =
                    UUID.fromString(registrationUpload.documents().getFirst().documentId());
            assertThat(contractOcrAnalysisService.findLatest(registrationId)).isEmpty();
            adminContractManualRegistration.complete(adminUserId, registrationId, registrationValues("수동 검수 임차인"));

            ContractJobSnapshot rejectionUpload = submitForReview("no-ocr-rejection-" + UUID.randomUUID());
            UUID rejectionId =
                    UUID.fromString(rejectionUpload.documents().getFirst().documentId());
            assertThat(contractOcrAnalysisService.findLatest(rejectionId)).isEmpty();
            assertThat(adminContractDocumentService
                            .reject(adminUserId, rejectionId, new AdminRejectContractDocumentCommand("EXPIRED", false))
                            .status())
                    .isEqualTo("REJECTED");
            contractOcrRecoveryService.recoverPending(100);
            contractOcrRecoveryService.recoverLegacyPending(100);
            adminUserDeletionWriter.delete(userId);
            assertThat(jdbc.queryForObject("select deleted_at from users where user_id = ?", Timestamp.class, userId))
                    .isNotNull();
        } finally {
            ocrTables.forEach(table -> jdbc.execute("alter table " + table + "_unavailable rename to " + table));
        }
    }

    @Test
    void notificationPersistenceFailureRollsBackTenantAndReviewDecision() throws Exception {
        ContractJobSnapshot created = submitForReview("rollback-" + UUID.randomUUID());
        String jobId = created.jobId();
        UUID documentId = UUID.fromString(created.documents().getFirst().documentId());
        doThrow(new IllegalStateException("notification insert failed"))
                .when(appenderTarget())
                .append(eq(userId), eq(jobId), anyInt(), anyInt(), any(), any());
        ContractOcrDraftValues values = registrationValues("롤백 임차인");
        assertThatThrownBy(() -> adminContractManualRegistration.complete(adminUserId, documentId, values))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("notification insert failed");
        verify(appenderTarget()).append(eq(userId), eq(jobId), anyInt(), anyInt(), any(), any());
        assertThat(count("tenants", "user_id", userId)).isZero();
        assertThat(count("contract_tenant_registration_receipts", "user_id", userId))
                .isZero();
        ContractJobSnapshot pending = contractJobService.getJob(userId, jobId);
        assertThat(pending.documents().getFirst().analysisStatus())
                .isEqualTo(ExternalContractAnalysisStatus.REVIEW_REQUIRED);
        assertThat(pending.documents().getFirst().decisionStatus()).isEqualTo(ExternalContractDecisionStatus.PENDING);
        // 먼저 반영한 draft 확정과 보관 행도 같은 트랜잭션으로 되돌아간다.
        assertThat(jdbc.queryForObject(
                        "select draft_revision from contract_documents where document_public_id = ?",
                        Integer.class,
                        documentId))
                .isZero();
        assertThat(count("contract_stored_documents", "document_public_id", documentId.toString()))
                .isZero();
    }

    @Test
    void settledResultIsSentOnceThroughTheGatewayAfterTheDecisionCommits() throws Exception {
        String tokenValue = registerActiveFcmToken();
        ContractJobSnapshot created = submitForReview("dispatch-" + UUID.randomUUID());
        UUID jobId = UUID.fromString(created.jobId());
        AtomicBoolean dispatchedInsideTransaction = new AtomicBoolean(true);
        AtomicBoolean sentInsideTransaction = new AtomicBoolean(true);
        AtomicInteger committedTenantsAtSend = new AtomicInteger(-1);
        AtomicInteger committedNotificationsAtSend = new AtomicInteger(-1);
        AtomicInteger committedOutboxesAtSend = new AtomicInteger(-1);
        AtomicBoolean committedMarkerAtSend = new AtomicBoolean(false);
        List<String> sentTokens = new CopyOnWriteArrayList<>();
        doAnswer(invocation -> {
                    dispatchedInsideTransaction.set(TransactionSynchronizationManager.isActualTransactionActive());
                    return invocation.callRealMethod();
                })
                .when(dispatcherTarget())
                .dispatchBatch(100);
        given(adminFcmClient.sendEach(anyList())).willAnswer(invocation -> {
            // FCM 호출 시점에 업무 트랜잭션은 이미 커밋됐고, 외부 호출을 감싸는 DB 트랜잭션도 없다.
            sentInsideTransaction.set(TransactionSynchronizationManager.isActualTransactionActive());
            committedTenantsAtSend.set(count("tenants", "user_id", userId));
            committedNotificationsAtSend.set(count("notifications", "user_id", userId));
            committedOutboxesAtSend.set(count("notification_outbox", "user_id", userId));
            committedMarkerAtSend.set(resultNotifiedAt(jobId) != null);
            List<AdminDispatchMessage> messages = invocation.getArgument(0);
            sentTokens.addAll(
                    messages.stream().map(AdminDispatchMessage::tokenValue).toList());
            return messages.stream()
                    .map(message -> AdminPushSendResult.success("message-" + message.tokenValue()))
                    .toList();
        });

        UUID documentId = UUID.fromString(created.documents().getFirst().documentId());
        ContractOcrDraftValues values = registrationValues("발송 임차인");
        adminContractManualRegistration.complete(adminUserId, documentId, values);

        verify(adminFcmClient, timeout(5_000).times(1)).sendEach(anyList());
        verify(dispatcherTarget(), timeout(5_000).times(1)).dispatchBatch(100);
        awaitOutboxStatus(NotificationDeliveryStatus.SENT);
        verify(dispatcherTarget(), after(500).times(1)).dispatchBatch(anyInt());
        verify(adminFcmClient, times(1)).sendEach(anyList());
        verify(pushGateway, never()).sendEach(anyList());
        assertThat(dispatchedInsideTransaction).isFalse();
        assertThat(sentInsideTransaction).isFalse();
        assertThat(committedTenantsAtSend).hasValue(1);
        assertThat(committedNotificationsAtSend).hasValue(1);
        assertThat(committedOutboxesAtSend).hasValue(1);
        assertThat(committedMarkerAtSend).isTrue();
        assertThat(sentTokens).containsExactly(tokenValue);
        assertThat(count("notification_outbox", "user_id", userId)).isEqualTo(1);
    }

    @Test
    void readyEventPublishedBeforeRollbackLeavesNoOutboxMarkerOrSend() throws Exception {
        registerActiveFcmToken();
        ContractJobSnapshot created = submitForReview("event-rollback-" + UUID.randomUUID());
        UUID jobId = UUID.fromString(created.jobId());
        doAnswer(invocation -> {
                    invocation.callRealMethod();
                    throw new IllegalStateException("decision commit failed after result recording");
                })
                .when(recorderTarget())
                .recordIfSettled(any());

        UUID documentId = UUID.fromString(created.documents().getFirst().documentId());
        ContractOcrDraftValues values = registrationValues("이벤트 롤백 임차인");
        assertThatThrownBy(() -> adminContractManualRegistration.complete(adminUserId, documentId, values))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("decision commit failed after result recording");

        verify(appenderTarget()).append(eq(userId), eq(jobId.toString()), anyInt(), anyInt(), any(), any());
        verify(dispatcherTarget(), after(1_000).never()).dispatchBatch(anyInt());
        verify(adminFcmClient, never()).sendEach(anyList());
        assertThat(count("notification_outbox", "user_id", userId)).isZero();
        assertThat(count("notifications", "user_id", userId)).isZero();
        assertThat(count("tenants", "user_id", userId)).isZero();
        assertThat(resultNotifiedAt(jobId)).isNull();
    }

    /** 반려 이력과 원본 참조·보존 작업은 남기되 파일 삭제 작업은 만들지 않는다. */
    private void assertSourcesPreserved(UUID documentId) {
        assertThat(jdbc.queryForObject(
                        "select count(*) from contract_storage_outbox where document_public_id = ?"
                                + " and operation_type = 'PURGE_PREFIX' and deleted_at is null",
                        Integer.class,
                        documentId))
                .isZero();
        assertThat(jdbc.queryForObject(
                        "select count(*) from contract_storage_outbox where operation_key = ? and deleted_at is null",
                        Integer.class,
                        "PROMOTE:SOURCES:" + documentId))
                .isEqualTo(1);
        assertThat(jdbc.queryForObject(
                        "select count(*) from contract_sources where document_public_id = ? and deleted_at is null",
                        Integer.class,
                        documentId))
                .isPositive();
    }

    private String registerActiveFcmToken() {
        String tokenValue = "contract-result-" + UUID.randomUUID();
        fcmTokenRepository.saveAndFlush(FcmToken.builder()
                .userId(userId)
                .value(tokenValue)
                .platform(Platform.ANDROID)
                .build());
        return tokenValue;
    }

    /** 선택 분석 결과가 남은 문서를 만든다. 분석 행은 contract-ocr만 만들므로 저장 형식대로 직접 넣는다. */
    private UUID insertAnalysis(UUID documentId) {
        UUID analysisId = UUID.randomUUID();
        jdbc.update("""
                insert into contract_ocr_analyses
                    (analysis_public_id, document_public_id, user_id, requested_by, status, requested_at,
                     deadline_at, completed_at, source_payload_json, result_json, created_at, updated_at)
                values (?, ?, ?, ?, 'SUCCEEDED', current_timestamp, current_timestamp, current_timestamp,
                        '{"schemaVersion":"1"}', '{"values":{}}', current_timestamp, current_timestamp)
                """, analysisId, documentId, userId, adminUserId);
        return analysisId;
    }

    private long rowVersion(UUID documentId) {
        return jdbc.queryForObject(
                "select row_version from contract_documents where document_public_id = ?", Long.class, documentId);
    }

    private Timestamp resultNotifiedAt(UUID jobId) {
        return jdbc.queryForObject(
                "select result_notified_at from contract_uploads where job_public_id = ?", Timestamp.class, jobId);
    }

    private Timestamp documentUpdatedAt(UUID documentId) {
        return jdbc.queryForObject(
                "select updated_at from contract_documents where document_public_id = ?", Timestamp.class, documentId);
    }

    /** 발송 결과 기록은 FCM 응답 뒤 별도 커밋이므로 비동기 리스너가 끝날 때까지 기다린다. */
    private void awaitOutboxStatus(NotificationDeliveryStatus expected) throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        int matchingOutboxes = 0;
        while (System.nanoTime() < deadline) {
            matchingOutboxes = jdbc.queryForObject(
                    "select count(*) from notification_outbox where user_id = ? and status = ?",
                    Integer.class,
                    userId,
                    expected.name());
            if (matchingOutboxes == 1) {
                return;
            }
            Thread.sleep(50);
        }
        assertThat(matchingOutboxes).isEqualTo(1);
    }

    /** 보존 작업은 커밋 뒤 비동기로 실행되므로 보관 행의 상태가 바뀔 때까지 기다린다. */
    private void awaitStoredStatus(UUID documentId, String expected) throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        String status = null;
        while (System.nanoTime() < deadline) {
            status = jdbc.queryForObject(
                    "select status from contract_stored_documents where document_public_id = ?",
                    String.class,
                    documentId);
            if (expected.equals(status)) {
                return;
            }
            Thread.sleep(50);
        }
        assertThat(status).isEqualTo(expected);
    }

    private ContractOcrDraftValues registrationValues(String name) throws Exception {
        return json.readValue("""
                {"name":"%s","roomNumber":"101","phone":"010-1234-5678",
                 "rentPrice":500000,"maintenanceFee":50000,"depositAmount":10000000,"paymentDay":10,
                 "billingTiming":"PREPAID","rentBillingCycle":"MONTHLY","startDate":"2026-09-01",
                 "endDate":"2027-08-31","contractType":"ROOM","parkingEnabled":false}
                """.formatted(name), ContractOcrDraftValues.class);
    }

    private AdminContractResultNotificationAppender appenderTarget() {
        return AopTestUtils.getUltimateTargetObject(adminContractResultNotificationAppender);
    }

    private AdminNotificationOutboxDispatcher dispatcherTarget() {
        return AopTestUtils.getUltimateTargetObject(adminNotificationOutboxDispatcher);
    }

    private ContractOcrJobResultRecorder recorderTarget() {
        return AopTestUtils.getUltimateTargetObject(contractOcrJobResultRecorder);
    }

    private ContractJobSnapshot submitForReview(String key) {
        ContractJobCreationResult created = contractJobService.createPutJob(userId, key, creationCommand());
        ContractJobSnapshot job = created.job();
        String sourceId = job.documents().getFirst().sources().getFirst().sourceId();
        CommitContractSourceCommand source = new CommitContractSourceCommand(sourceId, "v1");
        return contractJobService.submit(
                userId, job.jobId(), key + "-submit", new CommitContractJobCommand(List.of(source)));
    }

    private CreateContractJobCommand creationCommand() {
        CreateContractSourceCommand source =
                new CreateContractSourceCommand(0, "image/jpeg", 100, "A".repeat(43) + "=");
        CreateContractDocumentCommand document = new CreateContractDocumentCommand(List.of(source));
        return new CreateContractJobCommand(propertyId, List.of(document));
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
