package com.landy.admin.implementation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.net.URI;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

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
import org.testcontainers.junit.jupiter.Testcontainers;

import com.landy.admin.AdminCoreContractApplication;
import com.landy.admin.application.AdminContractDocumentService;
import com.landy.admin.application.dto.AdminContractDocumentSearchCriteria;
import com.landy.admin.application.dto.AdminContractPropertySelection;
import com.landy.admin.application.dto.AdminContractPropertyValues;
import com.landy.admin.application.dto.AdminContractRegistrationResult;
import com.landy.admin.global.exception.AdminException;
import com.landy.admin.infra.fcm.AdminFcmClient;
import com.landy.admin.infra.s3.AdminContractPresignedViewUrl;
import com.landy.admin.infra.s3.AdminContractSourceViewUrlIssuer;
import com.landy.contractocr.application.ContractOcrRecoveryService;
import com.landy.contractocr.application.dto.ContractOcrDraftArtifact;
import com.landy.contractocr.application.dto.ContractOcrDraftValues;
import com.landy.contractocr.application.dto.ContractOcrPreparedDraftArtifact;
import com.landy.contractocr.domain.entity.ContractOcrArtifactReference;
import com.landy.contractocr.domain.type.ContractOcrBillingCycle;
import com.landy.contractocr.domain.type.ContractOcrBillingTiming;
import com.landy.contractocr.domain.type.ContractOcrContractType;
import com.landy.contractocr.infra.ContractOcrSideEffectListener;
import com.landy.contractocr.infra.s3.ContractOcrDraftArtifactWriter;
import com.landy.contractocr.infra.s3.ContractOcrPrefixPurger;
import com.landy.contractocr.infra.s3.ContractOcrRetentionTagger;
import com.landy.core.fixture.FirebaseTestConfiguration;
import com.landy.core.fixture.SharedPostgres;
import com.landy.core.notification.implementation.send.PushGateway;
import com.landy.core.rental.contract.application.ContractDocumentService;
import com.landy.core.rental.contract.application.ContractJobService;
import com.landy.core.rental.contract.application.ContractRecoveryService;
import com.landy.core.rental.contract.application.ContractSourceVerifier;
import com.landy.core.rental.contract.application.ContractStoredDocumentService;
import com.landy.core.rental.contract.application.ContractStoredDocumentSnapshot;
import com.landy.core.rental.contract.domain.entity.ContractArtifactReference;
import com.landy.core.rental.contract.domain.entity.ContractCapacityGate;
import com.landy.core.rental.contract.implementation.ContractDocumentKeyFactory;
import com.landy.core.rental.contract.implementation.ContractStoredDocumentManager;
import com.landy.core.rental.contract.infra.ContractSideEffectListener;
import com.landy.core.rental.contract.infra.persistence.ContractCapacityGateRepository;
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
import com.landy.usecases.rental.contract.application.dto.ContractUploadDescriptor;
import com.landy.usecases.rental.contract.application.dto.CreateContractDocumentCommand;
import com.landy.usecases.rental.contract.application.dto.CreateContractJobCommand;
import com.landy.usecases.rental.contract.application.dto.CreateContractSourceCommand;
import com.landy.usecases.rental.contract.application.readmodel.ContractDocumentSnapshot;
import com.landy.usecases.rental.contract.application.readmodel.ContractJobSnapshot;
import com.landy.usecases.rental.contract.application.type.ExternalContractStoredDocumentStatus;

/**
 * 관리자 검수가 적재한 보존·삭제 작업을 사용자 경로(core)의 회수가 그대로 처리하는지 실제 PostgreSQL에서 대조한다.
 *
 * <p>사용자·관리자 파티션의 storage outbox는 두 모듈이 함께 소비하므로 어느 쪽이 집어도 같은 결과가 나와야 한다. 두 모듈의 자동 회수
 * 신호를 끄고 사례별로 선택한 경로를 명시적으로 회수해, 관리자가 쓴 작업 키·payload·보관 행의 활성화·삭제 결과를 대조한다.
 */
@SpringBootTest(
        classes = AdminCoreContractApplication.class,
        webEnvironment = SpringBootTest.WebEnvironment.NONE,
        properties = {"spring.flyway.enabled=true", "spring.jpa.hibernate.ddl-auto=validate"})
@Import(FirebaseTestConfiguration.class)
@Testcontainers(disabledWithoutDocker = true)
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class AdminContractStorageCoreContractTest {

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
    private ContractRecoveryService contractRecoveryService;

    @Autowired
    private ContractOcrRecoveryService contractOcrRecoveryService;

    @Autowired
    private ContractStoredDocumentManager contractStoredDocumentManager;

    @Autowired
    private ContractStoredDocumentService contractStoredDocumentService;

    @Autowired
    private ContractDocumentKeyFactory contractDocumentKeyFactory;

    @Autowired
    private AdminContractManualRegistration adminContractManualRegistration;

    @Autowired
    private AdminContractDecisionRecorder adminContractDecisionRecorder;

    @Autowired
    private AdminContractDocumentService adminContractDocumentService;

    @Autowired
    private ContractDocumentService contractDocumentService;

    @MockitoBean
    private AdminContractSourceViewUrlIssuer sourceViewUrlIssuer;

    @Autowired
    private JdbcTemplate jdbc;

    // 자동 회수 신호를 끄고 각 사례가 선택한 사용자/관리자 경로로 명시적으로 회수한다.
    @MockitoBean
    private ContractOcrSideEffectListener contractOcrSideEffectListener;

    @MockitoBean
    private ContractSideEffectListener contractSideEffectListener;

    @MockitoBean
    private PushGateway pushGateway;

    @MockitoBean
    private AdminFcmClient adminFcmClient;

    @MockitoBean
    private ContractPutUploadDescriptorIssuer contractPutUploadDescriptorIssuer;

    @MockitoBean
    private ContractSourceVerifier sourceVerifier;

    @MockitoBean
    private ContractArtifactRetentionTagger coreRetentionTagger;

    @MockitoBean
    private ContractStoredDocumentPurger corePurger;

    @MockitoBean
    private ContractOcrDraftArtifactWriter draftWriter;

    @MockitoBean
    private ContractOcrRetentionTagger contractOcrRetentionTagger;

    @MockitoBean
    private ContractOcrPrefixPurger contractOcrPurger;

    private Long userId;
    private Long propertyId;

    @BeforeEach
    void setup() {
        userId = createUser().getUserId();
        propertyId = properties
                .save(Property.builder().userId(userId).name("보존 대조 건물").build())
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
        when(draftWriter.prepare(any()))
                .thenAnswer(call -> new ContractOcrPreparedDraftArtifact(
                        call.getArgument(0, ContractOcrDraftArtifact.class), new byte[] {1}, "admin-checksum", "02"));
        when(draftWriter.write(anyString(), anyInt(), any()))
                .thenAnswer(call -> new ContractOcrArtifactReference(
                        call.getArgument(0) + "review/revisions/1/02.json", "draft-v1", "admin-checksum"));
    }

    @Test
    void userPathActivatesTheDraftStagedByTheAdministrator() throws Exception {
        ContractJobSnapshot created = submitForReview("activation-" + UUID.randomUUID());
        UUID documentId = UUID.fromString(created.documents().getFirst().documentId());
        String sourceKey = jdbc.queryForObject(
                "select object_key from contract_sources where document_public_id = ?", String.class, documentId);

        adminContractManualRegistration.complete(99L, documentId, registrationValues());
        String prefix = contractDocumentKeyFactory.documentPrefix(userId, created.jobId(), documentId.toString());
        ContractArtifactReference adminDraft =
                new ContractArtifactReference(prefix + "review/revisions/1/02.json", "draft-v1", "admin-checksum");
        awaitRecovered(() -> {
            contractRecoveryService.recoverPending(100);
            return "ACTIVE".equals(storedStatus(documentId));
        });

        verify(coreRetentionTagger)
                .markStored(List.of(new ContractArtifactReference(sourceKey, "v1", "A".repeat(43) + "="), adminDraft));
        verifyNoInteractions(contractOcrRetentionTagger, contractOcrPurger);
        ContractStoredDocumentSnapshot stored = contractStoredDocumentManager.getActiveOwned(userId, documentId);
        assertThat(stored.draftReference()).isEqualTo(adminDraft);
        assertThat(stored.draftRevision()).isEqualTo(1);
        assertThat(stored.warningCount()).isZero();
        ContractDocumentSnapshot document =
                contractJobService.getJob(userId, created.jobId()).documents().getFirst();
        assertThat(document.reviewState().storedDocumentStatus())
                .isEqualTo(ExternalContractStoredDocumentStatus.ACTIVE);
        assertThat(document.reviewState().draftRevision()).isEqualTo(1);
    }

    @ParameterizedTest
    @CsvSource({
        "false,false,false",
        "true,false,false",
        "false,true,false",
        "true,true,false",
        "true,false,true",
        "false,true,true"
    })
    void eitherStoragePathListsTheOriginalUnderTheActualRegistrationProperty(
            boolean createNew, boolean recoverByAdministrator, boolean reuseActiveDraft) throws Exception {
        ContractJobSnapshot created = submitForReview("target-property-" + UUID.randomUUID());
        UUID documentId = UUID.fromString(created.documents().getFirst().documentId());
        String originalPrefix =
                contractDocumentKeyFactory.documentPrefix(userId, created.jobId(), documentId.toString());
        if (reuseActiveDraft) {
            jdbc.update("""
                    insert into contract_stored_documents
                        (document_public_id, user_id, property_id, s3_prefix, status, draft_key, draft_version_id,
                         draft_checksum_sha256, draft_revision, warning_count, created_at, updated_at)
                    values (?, ?, ?, ?, 'ACTIVE', ?, 'old-v1', 'old-checksum', 1, 0, current_timestamp, current_timestamp)
                    """, documentId, userId, propertyId, originalPrefix, originalPrefix + "old-draft.json");
            jdbc.update(
                    "update contract_documents set stored_document_status = 'ACTIVE', draft_revision = 1 where document_public_id = ?",
                    documentId);
        }
        Long target = createNew
                ? null
                : properties.save(Property.create(userId, "선택 건물", "서울")).getPropertyId();
        AdminContractPropertySelection selection = createNew
                ? new AdminContractPropertySelection(null, null, new AdminContractPropertyValues("새 건물", "서울"))
                : new AdminContractPropertySelection(target, new AdminContractPropertyValues("수정 건물", null), null);
        AdminContractRegistrationResult registration =
                adminContractManualRegistration.complete(99L, documentId, registrationValues(), selection);
        String prefix = contractDocumentKeyFactory.documentPrefix(userId, created.jobId(), documentId.toString());
        assertThat(registration.propertyId()).isPositive().isNotEqualTo(propertyId);
        assertThat(jdbc.queryForObject(
                        "select property_id from contract_stored_documents where document_public_id = ?",
                        Long.class,
                        documentId))
                .isEqualTo(registration.propertyId());
        assertThat(jdbc.queryForObject(
                        "select property_id from contract_documents where document_public_id = ?",
                        Long.class,
                        documentId))
                .isEqualTo(propertyId);
        // 승격 전 재요청도 보관 행의 업로드 건물 identity를 다시 검사하거나 새 행을 만들지 않는다.
        assertThat(adminContractManualRegistration.complete(99L, documentId, registrationValues(), selection))
                .isEqualTo(registration);
        awaitRecovered(() -> {
            if (recoverByAdministrator) {
                contractOcrRecoveryService.recoverPending(100);
            } else {
                contractRecoveryService.recoverPending(100);
            }
            return "ACTIVE".equals(storedStatus(documentId));
        });
        ContractStoredDocumentSnapshot stored = contractStoredDocumentManager.getActiveOwned(userId, documentId);
        assertThat(stored.propertyId()).isEqualTo(registration.propertyId());
        assertThat(stored.s3Prefix()).isEqualTo(prefix);
        assertThat(stored.draftReference().key()).isEqualTo(prefix + "review/revisions/1/02.json");
        assertThat(contractStoredDocumentService
                        .getDocuments(userId, registration.propertyId(), 1, 20)
                        .items())
                .extracting("documentId")
                .contains(documentId);
        assertThat(contractStoredDocumentService
                        .getDocuments(userId, propertyId, 1, 20)
                        .items())
                .isEmpty();
        assertThat(adminContractManualRegistration.complete(99L, documentId, registrationValues(), selection))
                .isEqualTo(registration);
        assertThat(jdbc.queryForObject("select count(*) from properties where user_id = ?", Integer.class, userId))
                .isEqualTo(2);
        if (recoverByAdministrator) {
            String sourceKey = jdbc.queryForObject(
                    "select object_key from contract_sources where document_public_id = ?", String.class, documentId);
            // 원본만 보존하는 별도 작업도 어느 경로에서든 회수할 수 있다. 이 draft의 원본·검수본 보존은 정확히 한 번 검증한다.
            verify(contractOcrRetentionTagger)
                    .markStored(List.of(
                            new ContractOcrArtifactReference(sourceKey, "v1", "A".repeat(43) + "="),
                            new ContractOcrArtifactReference(
                                    prefix + "review/revisions/1/02.json", "draft-v1", "admin-checksum")));
        } else {
            verifyNoInteractions(contractOcrRetentionTagger, contractOcrPurger);
        }
    }

    @Test
    void failedManualRegistrationRollsBackThePropertyStoredDraftAndPromotion() {
        ContractJobSnapshot created = submitForReview("failed-new-property-" + UUID.randomUUID());
        UUID documentId = UUID.fromString(created.documents().getFirst().documentId());
        int priorStorageEvents = jdbc.queryForObject(
                "select count(*) from contract_storage_outbox where document_public_id = ?", Integer.class, documentId);
        ContractOcrDraftValues values = registrationValues();
        ContractOcrDraftValues invalid = new ContractOcrDraftValues(
                values.name(),
                values.roomNumber(),
                "invalid-phone",
                values.rentPrice(),
                values.maintenanceFee(),
                values.depositAmount(),
                values.paymentDay(),
                values.billingTiming(),
                values.rentBillingCycle(),
                values.startDate(),
                values.endDate(),
                values.contractType(),
                values.parkingEnabled(),
                values.vehicleNumber());
        AdminContractPropertySelection selection =
                new AdminContractPropertySelection(null, null, new AdminContractPropertyValues("롤백 건물", null));
        assertThatThrownBy(() -> adminContractManualRegistration.complete(99L, documentId, invalid, selection))
                .isInstanceOf(AdminException.class);
        assertThat(jdbc.queryForObject("select count(*) from properties where user_id = ?", Integer.class, userId))
                .isOne();
        assertThat(jdbc.queryForObject(
                        "select count(*) from contract_stored_documents where document_public_id = ?",
                        Integer.class,
                        documentId))
                .isZero();
        assertThat(jdbc.queryForObject(
                        "select count(*) from contract_storage_outbox where document_public_id = ?",
                        Integer.class,
                        documentId))
                .isEqualTo(priorStorageEvents);
        assertThat(jdbc.queryForObject(
                        "select decision_status from contract_documents where document_public_id = ?",
                        String.class,
                        documentId))
                .isEqualTo("PENDING");
    }

    @ParameterizedTest
    @CsvSource({"false, STORING, true", "true, ACTIVE, true", "false, ACTIVE, false", "true, STORING, false"})
    void rejectionPreservesViewableSourcesAcrossBothRecoveryPaths(
            boolean recoverByAdministrator, String oldStoredStatus, boolean submittedWithSourcePromotion)
            throws Exception {
        ContractJobSnapshot created = submitForReview("preserve-rejection-" + UUID.randomUUID());
        UUID documentId = UUID.fromString(created.documents().getFirst().documentId());
        String prefix = contractDocumentKeyFactory.documentPrefix(userId, created.jobId(), documentId.toString());
        String sourceKey = jdbc.queryForObject(
                "select object_key from contract_sources where document_public_id = ?", String.class, documentId);
        if (!submittedWithSourcePromotion) {
            // 이전 제출은 원본 전용 작업 없이 draft와 함께 보존했다.
            jdbc.update("delete from contract_storage_outbox where operation_key = ?", "PROMOTE:SOURCES:" + documentId);
        }
        jdbc.update("""
                insert into contract_stored_documents
                    (document_public_id, user_id, property_id, s3_prefix, status, draft_revision, warning_count,
                     created_at, updated_at)
                values (?, ?, ?, ?, ?, 0, 0, current_timestamp, current_timestamp)
                """, documentId, userId, propertyId, prefix, oldStoredStatus);
        jdbc.update(
                "update contract_documents set stored_document_status = ? where document_public_id = ?",
                oldStoredStatus,
                documentId);
        jdbc.update("""
                insert into contract_storage_outbox
                    (operation_key, operation_type, status, document_public_id, payload_json, available_at, attempts, created_at, updated_at)
                values (?, 'PROMOTE_ARTIFACTS', 'PENDING', ?, '{}', current_timestamp, 0, current_timestamp, current_timestamp)
                """, "PROMOTE:DRAFT:" + documentId + ":1:old", documentId);

        adminContractDecisionRecorder.reject(documentId, "UNREADABLE", true);
        adminContractDecisionRecorder.reject(documentId, "DUPLICATE", false);
        awaitRecovered(() -> {
            if (recoverByAdministrator) contractOcrRecoveryService.recoverPending(100);
            else contractRecoveryService.recoverPending(100);
            return "SUCCEEDED"
                    .equals(jdbc.queryForObject(
                            "select status from contract_storage_outbox where operation_key = ?",
                            String.class,
                            "PROMOTE:SOURCES:" + documentId));
        });

        if (recoverByAdministrator) {
            verify(contractOcrRetentionTagger)
                    .markStored(List.of(new ContractOcrArtifactReference(sourceKey, "v1", "A".repeat(43) + "=")));
        } else {
            verify(coreRetentionTagger)
                    .markStored(List.of(new ContractArtifactReference(sourceKey, "v1", "A".repeat(43) + "=")));
        }
        verifyNoInteractions(corePurger, contractOcrPurger);
        assertThat(storedStatus(documentId)).isNull();
        assertThat(jdbc.queryForObject(
                        "select count(*) from contract_storage_outbox where operation_key = ?",
                        Integer.class,
                        "PURGE:" + documentId))
                .isZero();
        assertThat(jdbc.queryForObject(
                        "select deleted_at is not null from contract_storage_outbox where operation_key = ?",
                        Boolean.class,
                        "PROMOTE:DRAFT:" + documentId + ":1:old"))
                .isTrue();
        assertThat(jdbc.queryForObject(
                        "select deleted_at is not null from contract_stored_documents where document_public_id = ?",
                        Boolean.class,
                        documentId))
                .isTrue();
        assertThat(contractStoredDocumentService
                        .getDocuments(userId, null, 1, 20)
                        .items())
                .isEmpty();
        assertThat(adminContractDocumentService.detail(documentId).status()).isEqualTo("REJECTED");
        assertThat(adminContractDocumentService
                        .list(
                                "COMPLETED",
                                null,
                                new AdminContractDocumentSearchCriteria(
                                        userId, null, null, "REJECTED", null, null, null, null),
                                0,
                                20)
                        .documents())
                .extracting(document -> document.documentId())
                .contains(documentId.toString());
        when(sourceViewUrlIssuer.issue(sourceKey, "v1"))
                .thenReturn(new AdminContractPresignedViewUrl(
                        "https://storage.example/preserved-source",
                        Instant.now().plusSeconds(600)));
        assertThat(adminContractDocumentService.files(99L, documentId).files())
                .singleElement()
                .satisfies(file -> assertThat(file.url()).isEqualTo("https://storage.example/preserved-source"));

        // 사용자가 명시적으로 제외하면 보존된 반려 원본도 기존 삭제 경로로 회수한다.
        contractDocumentService.discard(userId, created.jobId(), documentId.toString());
        contractRecoveryService.recoverPending(100);
        verify(corePurger).purge(prefix);
    }

    private String storedStatus(UUID documentId) {
        return jdbc.queryForObject(
                "select stored_document_status from contract_documents where document_public_id = ?",
                String.class,
                documentId);
    }

    /** 선택한 회수 경로가 기대 보관 상태를 확정할 때까지 확인한다. */
    private void awaitRecovered(java.util.function.BooleanSupplier recovered) throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while (System.nanoTime() < deadline) {
            if (recovered.getAsBoolean()) {
                return;
            }
            Thread.sleep(50);
        }
        assertThat(recovered.getAsBoolean()).isTrue();
    }

    private ContractOcrDraftValues registrationValues() {
        return new ContractOcrDraftValues(
                "보존 임차인",
                "101",
                "010-1234-5678",
                500000L,
                50000L,
                10000000L,
                10,
                ContractOcrBillingTiming.PREPAID,
                ContractOcrBillingCycle.MONTHLY,
                java.time.LocalDate.of(2026, 9, 1),
                java.time.LocalDate.of(2027, 8, 31),
                ContractOcrContractType.ROOM,
                false,
                null);
    }

    private ContractJobSnapshot submitForReview(String key) {
        ContractJobSnapshot job =
                contractJobService.createPutJob(userId, key, creationCommand()).job();
        String sourceId = job.documents().getFirst().sources().getFirst().sourceId();
        CommitContractSourceCommand source = new CommitContractSourceCommand(sourceId, "v1");
        return contractJobService.submit(userId, job.jobId(), null, new CommitContractJobCommand(List.of(source)));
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
}
