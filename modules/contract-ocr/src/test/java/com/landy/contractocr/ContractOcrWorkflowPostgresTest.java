package com.landy.contractocr;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.SpringBootConfiguration;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.persistence.autoconfigure.EntityScan;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.data.jpa.repository.config.EnableJpaRepositories;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.event.ApplicationEvents;
import org.springframework.test.context.event.RecordApplicationEvents;
import org.springframework.transaction.IllegalTransactionStateException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.junit.jupiter.Testcontainers;

import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;

import com.landy.contractocr.application.ContractOcrResultNotificationPort;
import com.landy.contractocr.domain.entity.ContractOcrDocument;
import com.landy.contractocr.domain.event.ContractOcrResultReadyEvent;
import com.landy.contractocr.domain.event.ContractOcrStorageReadyEvent;
import com.landy.contractocr.fixture.ContractOcrSharedPostgres;
import com.landy.contractocr.global.config.ContractOcrClockConfig;
import com.landy.contractocr.global.exception.ContractOcrErrorCode;
import com.landy.contractocr.global.exception.ContractOcrException;
import com.landy.contractocr.global.exception.ContractOcrRetryableException;
import com.landy.contractocr.implementation.ContractOcrAdmissionChecker;
import com.landy.contractocr.implementation.ContractOcrAnalysisRetention;
import com.landy.contractocr.implementation.ContractOcrIdempotencyExecutor;
import com.landy.contractocr.implementation.ContractOcrIdempotencyReceiptStore;
import com.landy.contractocr.implementation.ContractOcrJobReconciler;
import com.landy.contractocr.implementation.ContractOcrJobResultNotifier;
import com.landy.contractocr.implementation.ContractOcrJobResultRecorder;
import com.landy.contractocr.implementation.ContractOcrMetrics;
import com.landy.contractocr.implementation.ContractOcrRequestHasher;
import com.landy.contractocr.implementation.ContractOcrStorageOutboxAppender;
import com.landy.contractocr.implementation.ContractOcrUserDataEraser;
import com.landy.contractocr.infra.persistence.ContractOcrAnalysisRetentionRepository;
import com.landy.contractocr.infra.persistence.ContractOcrDocumentRepository;
import com.landy.contractocr.infra.s3.ContractOcrKeyFactory;

/**
 * job 집계·결과 알림 적재, 멱등 영수증, 전역 접수 한도, 회원 탈퇴 정리가 실제 PostgreSQL 스키마에서 사용자 경로와 같은 행·시각
 * 의미(업무 시각 UTC, 감사 시각 KST)를 남기는지 확인한다. 사용자 경로의 행은 JDBC로 만든다.
 */
@Testcontainers(disabledWithoutDocker = true)
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@ActiveProfiles("test")
@RecordApplicationEvents
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.NONE,
        classes = ContractOcrWorkflowPostgresTest.TestApplication.class,
        properties = {
            "spring.config.import=classpath:landy-runtime.yml,classpath:contract-ocr-test.yml",
            "spring.flyway.enabled=true",
            "spring.jpa.hibernate.ddl-auto=validate",
            "contract-ocr.admission.max-active-documents=2"
        })
class ContractOcrWorkflowPostgresTest {

    private static final Instant NOW = Instant.parse("2026-09-29T00:00:00Z");
    private static final ZoneId SEOUL = ZoneId.of("Asia/Seoul");
    private static final LocalDateTime NOW_UTC = LocalDateTime.ofInstant(NOW, ZoneOffset.UTC);
    private static final LocalDateTime NOW_KST = LocalDateTime.ofInstant(NOW, SEOUL);
    private static final String SCOPE = "DOCUMENT_RETRY";

    static final ContractOcrSharedPostgres.Database POSTGRES = ContractOcrSharedPostgres.newDatabase();

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
        registry.add("spring.datasource.driver-class-name", () -> "org.postgresql.Driver");
    }

    @Autowired
    ContractOcrJobReconciler reconciler;

    @Autowired
    ContractOcrJobResultNotifier notifier;

    @Autowired
    ContractOcrIdempotencyExecutor idempotency;

    @Autowired
    ContractOcrRequestHasher hasher;

    @Autowired
    ContractOcrAdmissionChecker admission;

    @Autowired
    ContractOcrUserDataEraser eraser;

    @Autowired
    MeterRegistry meterRegistry;

    @Autowired
    PlatformTransactionManager transactionManager;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    ApplicationEvents events;

    @MockitoBean
    ContractOcrResultNotificationPort resultNotifications;

    private final UUID jobId = UUID.randomUUID();

    @BeforeEach
    void clean() {
        for (String table : List.of(
                "contract_storage_outbox",
                "contract_stored_documents",
                "contract_ocr_action_outbox",
                "contract_ocr_outbox",
                "contract_ocr_attempts",
                "contract_ocr_analyses",
                "contract_sources",
                "contract_documents",
                "contract_uploads",
                "contract_idempotency_receipts",
                "contract_tenant_registration_receipts")) {
            jdbc.update("delete from " + table);
        }
    }

    @Test
    @DisplayName("처리 중 문서가 있으면 job을 7일 만료로 다시 열고 결과 표시를 비우며, 없으면 30일 만료로 완료한다")
    void reconcileFollowsDocumentStates() {
        insertJob("COMPLETED", NOW_UTC.minusHours(1));
        UUID document = insertDocument(0, "PROCESSING", "PENDING", null);

        tx().executeWithoutResult(status -> reconciler.reconcile(jobId));

        assertThat(job())
                .containsEntry("status", "PROCESSING")
                .containsEntry("completed_at", null)
                .containsEntry("result_notified_at", null)
                .containsEntry("committed_at", Timestamp.valueOf(NOW_UTC.minusDays(1)))
                .containsEntry("expires_at", Timestamp.valueOf(NOW_UTC.plusDays(7)))
                .containsEntry("updated_at", Timestamp.valueOf(NOW_KST))
                .containsEntry("row_version", 1L);

        jdbc.update(
                "update contract_documents set analysis_status = 'REVIEW_REQUIRED' where document_public_id = ?",
                document);
        tx().executeWithoutResult(status -> reconciler.reconcile(jobId));

        assertThat(job())
                .containsEntry("status", "COMPLETED")
                .containsEntry("completed_at", Timestamp.valueOf(NOW_UTC))
                .containsEntry("expires_at", Timestamp.valueOf(NOW_UTC.plusDays(30)))
                .containsEntry("row_version", 2L);
    }

    @Test
    @DisplayName("모든 문서 결정이 끝난 완료 job만 결과를 한 번 적재하고 등록 1건·문서 1건이면 그 식별자를 싣는다")
    void resultIsEnqueuedOnceWhenSettled() {
        insertJob("COMPLETED", null);
        UUID registered = insertDocument(0, "REVIEW_REQUIRED", "REGISTERED", 41L);

        assertThat(notifier.notifyIfSettled(jobId)).isTrue();
        assertThat(notifier.notifyIfSettled(jobId)).isFalse();

        verify(resultNotifications).enqueue(7L, jobId.toString(), 1, 0, 41L, registered.toString());
        assertThat(job()).containsEntry("result_notified_at", Timestamp.valueOf(NOW_UTC));
        assertThat(events.stream(ContractOcrResultReadyEvent.class)).hasSize(1);
    }

    @Test
    @DisplayName("결정 대기 문서가 있으면 결과를 적재하지 않고, 여러 문서면 문서 식별자와 단일 임차인을 싣지 않는다")
    void partialOrMultiDocumentResults() {
        insertJob("COMPLETED", null);
        insertDocument(0, "REVIEW_REQUIRED", "REGISTERED", 41L);
        UUID pending = insertDocument(1, "REVIEW_REQUIRED", "PENDING", null);
        insertDocument(2, "REVIEW_REQUIRED", "REGISTERED", 42L);

        assertThat(notifier.reconcileUnnotified(10)).isZero();
        verify(resultNotifications, never()).enqueue(anyLong(), anyString(), anyInt(), anyInt(), any(), any());

        jdbc.update(
                "update contract_documents set decision_status = 'DISCARDED' where document_public_id = ?", pending);
        assertThat(notifier.reconcileUnnotified(10)).isOne();

        verify(resultNotifications).enqueue(7L, jobId.toString(), 2, 1, null, null);
    }

    @Test
    @DisplayName("결과 적재는 호출 트랜잭션이 롤백되면 결과 표시도 남기지 않는다")
    void resultMarkerRollsBackWithCaller() {
        insertJob("COMPLETED", null);
        insertDocument(0, "REVIEW_REQUIRED", "DISCARDED", null);

        tx().executeWithoutResult(status -> {
            assertThat(notifier.notifyIfSettled(jobId)).isTrue();
            status.setRollbackOnly();
        });

        assertThat(job()).containsEntry("result_notified_at", null);
    }

    @Test
    @DisplayName("멱등 영수증은 처음 요청을 UTC 24시간 만료로 선점하고 같은 요청은 재생, 다른 payload는 충돌로 거절한다")
    void idempotencyClaimsReplaysAndConflicts() {
        UUID resource = UUID.randomUUID();
        AtomicInteger executions = new AtomicInteger();
        String payload = hasher.hashPayload(Map.of("value", 1));

        UUID first = idempotency.execute(
                SCOPE,
                7L,
                "admin-retry-a",
                payload,
                resource,
                () -> {
                    executions.incrementAndGet();
                    return resource;
                },
                replayed -> replayed);
        UUID replayed = idempotency.execute(
                SCOPE,
                7L,
                "admin-retry-a",
                payload,
                resource,
                () -> {
                    executions.incrementAndGet();
                    return resource;
                },
                id -> id);

        assertThat(first).isEqualTo(resource);
        assertThat(replayed).isEqualTo(resource);
        assertThat(executions).hasValue(1);
        assertThat(jdbc.queryForMap("select * from contract_idempotency_receipts"))
                .containsEntry("scope", SCOPE)
                .containsEntry("user_id", 7L)
                .containsEntry("resource_public_id", resource)
                .containsEntry("response_resource_public_id", resource)
                .containsEntry("idempotency_key_hash", hasher.hashIdempotencyKey("admin-retry-a"))
                .containsEntry("payload_hash", payload)
                .containsEntry("expires_at", Timestamp.valueOf(NOW_UTC.plusHours(24)))
                .containsEntry("created_at", Timestamp.valueOf(NOW_KST));
        assertThatThrownBy(() ->
                        idempotency.execute(SCOPE, 7L, "admin-retry-a", "other", resource, () -> resource, id -> id))
                .isInstanceOf(ContractOcrException.class)
                .extracting("errorCode")
                .isEqualTo(ContractOcrErrorCode.CONTRACT_OCR_IDEMPOTENCY_CONFLICT);
        assertThat(meterRegistry
                        .get("contract.ocr.idempotency")
                        .tag("result", "replay")
                        .counter()
                        .count())
                .isOne();
        assertThat(meterRegistry
                        .get("contract.ocr.idempotency")
                        .tag("result", "conflict")
                        .counter()
                        .count())
                .isOne();
    }

    @Test
    @DisplayName("작업이 실패하면 영수증도 롤백되고, 만료된 영수증은 KST로 삭제 표시한 뒤 같은 키를 다시 선점한다")
    void failedWorkAndExpiredReceiptsReleaseTheKey() {
        UUID resource = UUID.randomUUID();
        assertThatThrownBy(() -> idempotency.execute(
                        SCOPE,
                        7L,
                        "key",
                        "payload",
                        resource,
                        () -> {
                            throw new IllegalStateException("work failed");
                        },
                        id -> id))
                .isInstanceOf(IllegalStateException.class);
        assertThat(jdbc.queryForObject("select count(*) from contract_idempotency_receipts", Long.class))
                .isZero();

        insertReceipt("old-key-hash", NOW_UTC.minusSeconds(1));
        insertReceipt(hasher.hashIdempotencyKey("key"), NOW_UTC);
        assertThat(idempotency.execute(SCOPE, 7L, "key", "payload", resource, () -> resource, id -> id))
                .isEqualTo(resource);
        assertThat(idempotency.deleteExpired(10)).isOne();

        assertThat(jdbc.queryForList(
                        "select deleted_at from contract_idempotency_receipts order by contract_ocr_idempotency_receipt_id",
                        LocalDateTime.class))
                .containsExactly(NOW_KST, NOW_KST, null);
    }

    @Test
    @DisplayName("전역 검수 한도는 사용자 접수와 같은 잠금 행·집계 기준으로 재시도 추가분 0까지 검사하고 초과하면 재시도 신호를 낸다")
    void admissionUsesTheSharedGateAndCount() {
        insertDocument(0, "REVIEW_REQUIRED", "PENDING", null);
        insertDocument(1, "UPLOADING", "PENDING", null);
        insertDocument(2, "REVIEW_REQUIRED", "REGISTERED", 41L);

        tx().executeWithoutResult(status -> admission.assertDocumentCapacity(0));
        tx().executeWithoutResult(status -> admission.assertDocumentCapacity(1));
        insertDocument(3, "RETRYABLE_FAILED", "PENDING", null);
        insertDocument(4, "FINAL_FAILED", "PENDING", null);

        assertThatThrownBy(() -> tx().executeWithoutResult(status -> admission.assertDocumentCapacity(0)))
                .isInstanceOfSatisfying(ContractOcrRetryableException.class, exception -> {
                    assertThat(exception.getErrorCode())
                            .isEqualTo(ContractOcrErrorCode.CONTRACT_OCR_GLOBAL_CONTRACT_CAPACITY_EXCEEDED);
                    assertThat(exception.getRetryAfter()).isEqualTo(Duration.ofSeconds(30));
                });
        assertThat(meterRegistry
                        .get("contract.ocr.admission")
                        .tag("result", "rejected")
                        .tag("reason", "CONTRACT_OCR_GLOBAL_CONTRACT_CAPACITY_EXCEEDED")
                        .counter()
                        .count())
                .isOne();
    }

    @Test
    @DisplayName("회원 탈퇴는 workflow를 삭제 표시하고 보존 작업을 끊은 뒤 문서마다 경로 삭제를 적재한다")
    void eraseDocumentsMatchesUserDeletion() {
        insertJob("COMPLETED", null);
        UUID stored = insertDocument(0, "REVIEW_REQUIRED", "REGISTERED", 41L);
        UUID workflowOnly = insertDocument(1, "FINAL_FAILED", "DISCARDED", null);
        insertStored(stored, "custom/prefix/");
        jdbc.update("""
                insert into contract_storage_outbox
                    (operation_key, operation_type, status, document_public_id, payload_json, available_at, attempts,
                     created_at, updated_at)
                values (?, 'PROMOTE_ARTIFACTS', 'PENDING', ?, '{}', ?, 0, ?, ?)
                """, "PROMOTE:SOURCES:" + stored, stored, NOW_UTC, NOW_KST, NOW_KST);
        insertReceipt("hash", NOW_UTC.plusDays(1));

        tx().executeWithoutResult(status -> eraser.eraseDocuments(7L));

        assertThat(jdbc.queryForList(
                        "select deleted_at, updated_at, row_version from contract_documents order by document_index"))
                .allSatisfy(row -> assertThat(row)
                        .containsEntry("deleted_at", Timestamp.valueOf(NOW_KST))
                        .containsEntry("updated_at", Timestamp.valueOf(NOW_KST))
                        .containsEntry("row_version", 1L));
        assertThat(job())
                .containsEntry("deleted_at", Timestamp.valueOf(NOW_KST))
                .containsEntry("row_version", 1L);
        assertThat(jdbc.queryForObject("select deleted_at from contract_idempotency_receipts", LocalDateTime.class))
                .isEqualTo(NOW_KST);
        assertThat(jdbc.queryForMap("select status, deleted_at from contract_stored_documents"))
                .containsEntry("status", "DELETING")
                .containsEntry("deleted_at", null);
        assertThat(jdbc.queryForObject(
                        "select deleted_at from contract_storage_outbox where operation_key = ?",
                        LocalDateTime.class,
                        "PROMOTE:SOURCES:" + stored))
                .isEqualTo(NOW_KST);
        assertThat(jdbc.queryForMap(
                        "select payload_json, status from contract_storage_outbox where operation_key = ?",
                        "PURGE:" + stored))
                .containsEntry("status", "PENDING")
                .containsEntry("payload_json", "{\"documentId\":\"" + stored + "\",\"prefix\":\"custom/prefix/\"}");
        assertThat(jdbc.queryForObject(
                        "select payload_json from contract_storage_outbox where operation_key = ?",
                        String.class,
                        "PURGE:" + workflowOnly))
                .isEqualTo("{\"documentId\":\"" + workflowOnly + "\",\"prefix\":\"temporary/users/7/jobs/" + jobId
                        + "/documents/" + workflowOnly + "/\"}");
        assertThat(events.stream(ContractOcrStorageReadyEvent.class)).hasSize(2);
    }

    @Test
    @DisplayName("회원 탈퇴의 분석 정리는 payload를 비우고 삭제 표시하며 탈퇴 트랜잭션 밖에서는 실행하지 않는다")
    void eraseAnalysesRequiresTheDeletionTransaction() {
        UUID analysis = UUID.randomUUID();
        jdbc.update("""
                insert into contract_ocr_analyses
                    (analysis_public_id, document_public_id, user_id, requested_by, status, requested_at, deadline_at,
                     source_payload_json, result_json, created_at, updated_at)
                values (?, ?, 7, 1, 'SUCCEEDED', ?, ?, '{"sources":[]}', '{"values":{}}', ?, ?)
                """, analysis, UUID.randomUUID(), Timestamp.from(NOW), Timestamp.from(NOW), NOW_KST, NOW_KST);

        assertThatThrownBy(() -> eraser.eraseAnalyses(7L)).isInstanceOf(IllegalTransactionStateException.class);
        tx().executeWithoutResult(status -> eraser.eraseAnalyses(7L));

        assertThat(jdbc.queryForMap(
                        "select source_payload_json, result_json, deleted_at, updated_at from contract_ocr_analyses"))
                .containsEntry("source_payload_json", "{}")
                .containsEntry("result_json", null)
                .containsEntry("deleted_at", Timestamp.valueOf(NOW_KST))
                .containsEntry("updated_at", Timestamp.valueOf(NOW_KST));
    }

    private void insertJob(String status, LocalDateTime completedAt) {
        LocalDateTime created = NOW_KST.minusDays(1);
        jdbc.update("""
                insert into contract_uploads
                    (job_public_id, user_id, property_id, status, expires_at, committed_at, completed_at, row_version,
                     created_at, updated_at)
                values (?, 7, 11, ?, ?, ?, ?, 0, ?, ?)
                """, jobId, status, NOW_UTC.plusDays(1), NOW_UTC.minusDays(1), completedAt, created, created);
    }

    private UUID insertDocument(int index, String analysisStatus, String decisionStatus, Long tenantId) {
        UUID documentId = UUID.randomUUID();
        LocalDateTime created = NOW_KST.minusDays(1);
        jdbc.update("""
                insert into contract_documents
                    (document_public_id, job_public_id, user_id, property_id, document_index, analysis_status,
                     decision_status, tenant_id, draft_revision, warning_count, row_version, created_at, updated_at)
                values (?, ?, 7, 11, ?, ?, ?, ?, 0, 0, 0, ?, ?)
                """, documentId, jobId, index, analysisStatus, decisionStatus, tenantId, created, created);
        return documentId;
    }

    private void insertStored(UUID documentId, String prefix) {
        jdbc.update("""
                insert into contract_stored_documents
                    (document_public_id, user_id, property_id, s3_prefix, status, draft_revision, warning_count,
                     created_at, updated_at)
                values (?, 7, 11, ?, 'ACTIVE', 1, 0, ?, ?)
                """, documentId, prefix, NOW_KST, NOW_KST);
    }

    private void insertReceipt(String keyHash, LocalDateTime expiresAt) {
        UUID resource = UUID.randomUUID();
        jdbc.update("""
                insert into contract_idempotency_receipts
                    (scope, user_id, resource_public_id, idempotency_key_hash, payload_hash,
                     response_resource_public_id, expires_at, created_at, updated_at)
                values (?, 7, ?, ?, 'payload', ?, ?, ?, ?)
                """, SCOPE, resource, keyHash, resource, expiresAt, NOW_KST, NOW_KST);
    }

    private Map<String, Object> job() {
        return jdbc.queryForMap("select * from contract_uploads where job_public_id = ?", jobId);
    }

    private TransactionTemplate tx() {
        return new TransactionTemplate(transactionManager);
    }

    @SpringBootConfiguration
    @EnableAutoConfiguration
    @EntityScan(basePackageClasses = ContractOcrDocument.class)
    @EnableJpaRepositories(basePackageClasses = ContractOcrDocumentRepository.class)
    @Import({
        ContractOcrJobReconciler.class,
        ContractOcrJobResultRecorder.class,
        ContractOcrJobResultNotifier.class,
        ContractOcrRequestHasher.class,
        ContractOcrIdempotencyReceiptStore.class,
        ContractOcrIdempotencyExecutor.class,
        ContractOcrAdmissionChecker.class,
        ContractOcrMetrics.class,
        ContractOcrUserDataEraser.class,
        ContractOcrStorageOutboxAppender.class,
        ContractOcrKeyFactory.class,
        ContractOcrAnalysisRetention.class,
        ContractOcrAnalysisRetentionRepository.class
    })
    static class TestApplication {

        /** 서울 시간대의 고정 시각이다. 감사 시각은 KST, 업무 시각은 UTC로 갈라진다. */
        @Bean(name = ContractOcrClockConfig.CONTRACT_OCR_CLOCK, defaultCandidate = false)
        Clock contractOcrClock() {
            return Clock.fixed(NOW, SEOUL);
        }

        @Bean
        MeterRegistry meterRegistry() {
            return new SimpleMeterRegistry();
        }
    }
}
