package com.landy.contractocr;

import static org.assertj.core.api.Assertions.assertThat;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.UUID;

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
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.junit.jupiter.Testcontainers;

import com.landy.contractocr.application.dto.ContractOcrClaimDecision;
import com.landy.contractocr.application.dto.ContractOcrLegacyPromotionTask;
import com.landy.contractocr.application.dto.ContractOcrLegacyStorageMessage;
import com.landy.contractocr.domain.entity.ContractOcrArtifactReference;
import com.landy.contractocr.domain.entity.ContractOcrLegacyAttempt;
import com.landy.contractocr.fixture.ContractOcrSharedPostgres;
import com.landy.contractocr.global.config.ContractOcrClockConfig;
import com.landy.contractocr.implementation.ContractOcrJobReconciler;
import com.landy.contractocr.implementation.ContractOcrLegacyActionAppender;
import com.landy.contractocr.implementation.ContractOcrLegacyAttemptReconciler;
import com.landy.contractocr.implementation.ContractOcrLegacyCallbackRecorder;
import com.landy.contractocr.implementation.ContractOcrLegacyClaimRecorder;
import com.landy.contractocr.implementation.ContractOcrLegacyMetrics;
import com.landy.contractocr.implementation.ContractOcrLegacyPromotionAppender;
import com.landy.contractocr.implementation.ContractOcrLegacyPromotionRecorder;
import com.landy.contractocr.implementation.ContractOcrLegacyStoredDocumentWriter;
import com.landy.contractocr.infra.persistence.ContractOcrLegacyAttemptRepository;
import com.landy.contractocr.infra.s3.ContractOcrKeyFactory;

/**
 * 이전 worker 실행 경로가 실제 PostgreSQL 스키마(ddl validate)에서 같은 행을 잠그고 갱신하며, 사용자 경로가 만든 문서·보관·
 * storage outbox 행의 다른 컬럼을 덮어쓰지 않는지 확인한다. 사용자 경로의 행은 JDBC로 만든다.
 */
@Testcontainers(disabledWithoutDocker = true)
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@org.springframework.test.context.ActiveProfiles("test")
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.NONE,
        classes = ContractOcrLegacyPostgresTest.TestApplication.class,
        properties = {
            "spring.config.import=classpath:landy-runtime.yml,classpath:contract-ocr-test.yml",
            "spring.flyway.enabled=true",
            "spring.jpa.hibernate.ddl-auto=validate",
            "spring.jpa.open-in-view=false",
            "contract.legacy-processing-mode=manual"
        })
class ContractOcrLegacyPostgresTest {

    // attempt 마감(NOW + 300초)보다 앞선 고정 시각이어야 claim이 선점을 허용한다.
    private static final Instant NOW = Instant.parse("2026-09-29T00:00:00Z");
    private static final ContractOcrArtifactReference DRAFT = new ContractOcrArtifactReference("draft", "v1", "sha");

    static final ContractOcrSharedPostgres.Database POSTGRES = ContractOcrSharedPostgres.newDatabase();

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
        registry.add("spring.datasource.driver-class-name", () -> "org.postgresql.Driver");
    }

    @Autowired
    ContractOcrLegacyClaimRecorder claims;

    @Autowired
    ContractOcrLegacyAttemptReconciler reconciler;

    @Autowired
    ContractOcrLegacyPromotionRecorder promotions;

    @Autowired
    ContractOcrLegacyCallbackRecorder callbacks;

    @Autowired
    ContractOcrLegacyAttemptRepository attempts;

    @Autowired
    PlatformTransactionManager transactionManager;

    @Autowired
    JdbcTemplate jdbc;

    @MockitoBean
    ContractOcrLegacyMetrics metrics;

    private final UUID jobId = UUID.randomUUID();
    private final UUID documentId = UUID.randomUUID();
    private final UUID attemptId = UUID.randomUUID();

    @BeforeEach
    void clean() {
        jdbc.update("delete from contract_ocr_action_outbox");
        jdbc.update("delete from contract_storage_outbox");
        jdbc.update("delete from contract_stored_documents");
        attempts.deleteAllInBatch();
        jdbc.update("delete from contract_documents");
        jdbc.update("delete from contract_uploads");
    }

    @Test
    void claim_작업을_직접_호출해도_상태가_커밋되고_다른_invocation은_거절된다() {
        queuedDocumentAndAttempt(NOW.plusSeconds(300));

        assertThat(claims.claim(attemptId, "first").decision()).isEqualTo(ContractOcrClaimDecision.PROCEED);
        ContractOcrLegacyAttempt saved =
                attempts.findByAttemptPublicIdAndDeletedAtIsNull(attemptId).orElseThrow();
        assertThat(saved.getStatus().name()).isEqualTo("PROCESSING");
        assertThat(saved.getInvocationId()).isEqualTo("first");
        assertThat(documentColumn("analysis_status")).isEqualTo("PROCESSING");
        assertThat(documentColumn("current_attempt_status")).isEqualTo("PROCESSING");
        // 같은 invocation 재호출(worker 재시도)은 커밋된 선점 상태를 읽고도 PROCEED한다.
        assertThat(claims.claim(attemptId, "first").decision()).isEqualTo(ContractOcrClaimDecision.PROCEED);
        assertThat(claims.claim(attemptId, "second").decision()).isEqualTo(ContractOcrClaimDecision.STOP);
        assertThat(attempts.findByAttemptPublicIdAndDeletedAtIsNull(attemptId)
                        .orElseThrow()
                        .getInvocationId())
                .isEqualTo("first");
    }

    @Test
    void claim_상위_트랜잭션이_롤백되면_attempt와_document가_함께_되돌아간다() {
        queuedDocumentAndAttempt(NOW.plusSeconds(300));

        new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
            assertThat(claims.claim(attemptId, "rolled-back").decision()).isEqualTo(ContractOcrClaimDecision.PROCEED);
            status.setRollbackOnly();
        });

        ContractOcrLegacyAttempt saved =
                attempts.findByAttemptPublicIdAndDeletedAtIsNull(attemptId).orElseThrow();
        assertThat(saved.getStatus().name()).isEqualTo("QUEUED");
        assertThat(saved.getInvocationId()).isNull();
        assertThat(documentColumn("analysis_status")).isEqualTo("QUEUED");
    }

    @Test
    @DisplayName("deadline sweep는 만료된 진행 attempt만 실패로 회수하고 문서를 재시도 대기로 돌린다")
    void deadlineSweepOnlyReconcilesExpiredRunningAttempts() {
        insertJob();
        queuedDocumentAndAttempt(NOW.minusSeconds(1));
        jdbc.update(
                "update contract_ocr_attempts set status = 'PROCESSING', invocation_id = 'invoke-1'"
                        + " where attempt_public_id = ?",
                attemptId);
        UUID active = insertAttempt(UUID.randomUUID(), "PROCESSING", NOW.plusSeconds(60));
        UUID finalizing = insertAttempt(UUID.randomUUID(), "FINALIZING", NOW.minusSeconds(1));

        assertThat(reconciler.reconcileExpiredAttempts(10)).isOne();

        assertThat(attemptStatus(attemptId)).isEqualTo("FAILED");
        assertThat(attemptStatus(active)).isEqualTo("PROCESSING");
        assertThat(attemptStatus(finalizing)).isEqualTo("FINALIZING");
        assertThat(documentColumn("analysis_status")).isEqualTo("RETRYABLE_FAILED");
        assertThat(documentColumn("error_type")).isEqualTo("WORKER_TIMEOUT");
        assertThat(documentColumn("retry_available_at"))
                .isEqualTo(Timestamp.valueOf(LocalDateTime.ofInstant(NOW.plusSeconds(60), ZoneOffset.UTC)));
    }

    @Test
    @DisplayName("이전 attempt 선점은 공용 보존 작업을 건드리지 않고 attempt 보존 작업만 집는다")
    void legacyClaimOnlyTakesAttemptPromotions() {
        LocalDateTime created = local(NOW.minusSeconds(60));
        jdbc.update("""
                insert into contract_storage_outbox
                    (operation_key, operation_type, status, document_public_id, attempt_public_id,
                     payload_json, available_at, created_at, updated_at)
                values (?, 'PROMOTE_ARTIFACTS', 'PENDING', ?, null, '{}', ?, ?, ?)
                """, "PROMOTE:SOURCES:" + documentId, documentId, created, created, created);
        insertPromotion(UUID.randomUUID(), "{}");

        List<ContractOcrLegacyStorageMessage> claimed = promotions.claim(10);

        assertThat(claimed).hasSize(1);
        assertThat(jdbc.queryForObject(
                        "select status from contract_storage_outbox where operation_key = ?",
                        String.class,
                        "PROMOTE:SOURCES:" + documentId))
                .isEqualTo("PENDING");
    }

    @Test
    @DisplayName("완료 callback은 보관 행과 attempt 보존 작업을 한 번만 만들고 문서를 보존 대기로 넘긴다")
    void completionCreatesStoredRowAndPromotionOnce() {
        insertJob();
        queuedDocumentAndAttempt(NOW.plusSeconds(300));
        claims.claim(attemptId, "invoke-1");

        callbacks.acceptCompletion(attemptId, "invoke-1", DRAFT, 2, List.of(DRAFT));
        callbacks.acceptCompletion(attemptId, "invoke-1", DRAFT, 2, List.of(DRAFT));

        String prefix = "temporary/users/7/jobs/" + jobId + "/documents/" + documentId + "/";
        assertThat(jdbc.queryForMap(
                        "select status, s3_prefix, user_id from contract_stored_documents"
                                + " where document_public_id = ?",
                        documentId))
                .containsEntry("status", "STORING")
                .containsEntry("s3_prefix", prefix)
                .containsEntry("user_id", 7L);
        Map<String, Object> promotion = jdbc.queryForMap(
                "select status, attempt_public_id, payload_json from contract_storage_outbox"
                        + " where operation_key = ?",
                "PROMOTE:" + attemptId);
        assertThat(promotion).containsEntry("status", "PENDING").containsEntry("attempt_public_id", attemptId);
        assertThat((String) promotion.get("payload_json"))
                .contains("\"attemptId\":\"" + attemptId + "\"")
                .contains("\"completeAnalysis\":true")
                .contains("\"warningCount\":2");
        assertThat(documentColumn("analysis_status")).isEqualTo("STORING");
        assertThat(documentColumn("current_attempt_status")).isEqualTo("FINALIZING");
        assertThat(attemptStatus(attemptId)).isEqualTo("FINALIZING");
        assertThat(jdbc.queryForObject("select count(*) from contract_storage_outbox", Long.class))
                .isOne();
    }

    @Test
    @DisplayName("보존 완료는 같은 행의 다른 컬럼을 보존한 채 검수 대기·보관본 활성화·자동 등록을 확정한다")
    void promotionCompletionKeepsSharedColumns() {
        insertJob();
        queuedDocumentAndAttempt(NOW.plusSeconds(300));
        jdbc.update(
                "update contract_ocr_attempts set status = 'FINALIZING', invocation_id = 'invoke-1'"
                        + " where attempt_public_id = ?",
                attemptId);
        jdbc.update("""
                update contract_documents
                set analysis_status = 'STORING', analysis_stage = 'STORAGE', current_attempt_status = 'FINALIZING',
                    stored_document_status = 'STORING', draft_revision = 4
                where document_public_id = ?
                """, documentId);
        jdbc.update("""
                insert into contract_stored_documents
                    (document_public_id, user_id, property_id, s3_prefix, status, draft_revision, warning_count,
                     created_at, updated_at)
                values (?, 7, 11, 'prefix/', 'STORING', 0, 0, ?, ?)
                """, documentId, local(NOW), local(NOW));
        Long rowVersion = jdbc.queryForObject(
                "select row_version from contract_documents where document_public_id = ?", Long.class, documentId);
        Long eventId = insertPromotion(attemptId, "{}");
        promotions.claim(10);

        promotions.completePromotion(
                eventId, new ContractOcrLegacyPromotionTask(documentId, attemptId, DRAFT, 2, true, List.of(DRAFT)));

        Map<String, Object> document = jdbc.queryForMap(
                "select analysis_status, current_attempt_status, stored_document_status, warning_count,"
                        + " draft_revision, decision_status, row_version from contract_documents"
                        + " where document_public_id = ?",
                documentId);
        assertThat(document)
                .containsEntry("analysis_status", "REVIEW_REQUIRED")
                .containsEntry("current_attempt_status", "SUCCEEDED")
                .containsEntry("stored_document_status", "ACTIVE")
                .containsEntry("warning_count", 2)
                .containsEntry("draft_revision", 4)
                .containsEntry("decision_status", "PENDING")
                .containsEntry("row_version", rowVersion + 1);
        assertThat(jdbc.queryForObject(
                        "select status from contract_stored_documents where document_public_id = ?",
                        String.class,
                        documentId))
                .isEqualTo("ACTIVE");
        assertThat(attemptStatus(attemptId)).isEqualTo("SUCCEEDED");
        assertThat(jdbc.queryForObject(
                        "select status from contract_storage_outbox where contract_ocr_storage_outbox_id = ?",
                        String.class,
                        eventId))
                .isEqualTo("SUCCEEDED");
        assertThat(jdbc.queryForObject(
                        "select operation_key from contract_ocr_action_outbox where attempt_public_id = ?",
                        String.class,
                        attemptId))
                .isEqualTo("AUTO_REGISTER:" + attemptId);
        assertThat(jdbc.queryForObject(
                        "select status from contract_uploads where job_public_id = ?", String.class, jobId))
                .isEqualTo("COMPLETED");
    }

    /** 사용자 경로가 만든 업로드 묶음(job)이다. */
    private void insertJob() {
        LocalDateTime created = local(NOW.minusSeconds(600));
        jdbc.update("""
                insert into contract_uploads
                    (job_public_id, user_id, property_id, status, expires_at, row_version, created_at, updated_at)
                values (?, 7, 11, 'UPLOADING', ?, 0, ?, ?)
                """, jobId, local(NOW.plusSeconds(3600)), created, created);
    }

    /** 이전 버전이 attempt를 대기열에 올린 문서다. */
    private void queuedDocumentAndAttempt(Instant deadline) {
        LocalDateTime created = local(NOW.minusSeconds(600));
        jdbc.update("""
                insert into contract_documents
                    (document_public_id, job_public_id, user_id, property_id, document_index, analysis_status,
                     analysis_stage, decision_status, current_attempt_public_id, current_attempt_status,
                     draft_revision, warning_count, row_version, created_at, updated_at)
                values (?, ?, 7, 11, 0, 'QUEUED', 'ANALYSIS', 'PENDING', ?, 'QUEUED', 0, 0, 0, ?, ?)
                """, documentId, jobId, attemptId, created, created);
        insertAttempt(attemptId, "QUEUED", deadline);
    }

    private UUID insertAttempt(UUID id, String status, Instant deadline) {
        LocalDateTime created = local(NOW.minusSeconds(600));
        jdbc.update("""
                insert into contract_ocr_attempts
                    (attempt_public_id, document_public_id, job_public_id, user_id, stage, status, deadline_at,
                     retry_count, created_at, updated_at)
                values (?, ?, ?, 7, 'ANALYSIS', ?, ?, 0, ?, ?)
                """, id, documentId, jobId, status, local(deadline), created, created);
        return id;
    }

    private Long insertPromotion(UUID attempt, String payload) {
        LocalDateTime created = local(NOW.minusSeconds(60));
        jdbc.update("""
                insert into contract_storage_outbox
                    (operation_key, operation_type, status, job_public_id, document_public_id, attempt_public_id,
                     payload_json, available_at, created_at, updated_at)
                values (?, 'PROMOTE_ARTIFACTS', 'PENDING', ?, ?, ?, ?, ?, ?, ?)
                """, "PROMOTE:" + attempt, jobId, documentId, attempt, payload, created, created, created);
        return jdbc.queryForObject(
                "select contract_ocr_storage_outbox_id from contract_storage_outbox where operation_key = ?",
                Long.class,
                "PROMOTE:" + attempt);
    }

    private Object documentColumn(String column) {
        return jdbc.queryForObject(
                "select " + column + " from contract_documents where document_public_id = ?", Object.class, documentId);
    }

    private String attemptStatus(UUID id) {
        return jdbc.queryForObject(
                "select status from contract_ocr_attempts where attempt_public_id = ?", String.class, id);
    }

    private static LocalDateTime local(Instant instant) {
        return LocalDateTime.ofInstant(instant, ZoneOffset.UTC);
    }

    @SpringBootConfiguration
    @EnableAutoConfiguration
    @EntityScan(basePackageClasses = ContractOcrLegacyAttempt.class)
    @EnableJpaRepositories(basePackageClasses = ContractOcrLegacyAttemptRepository.class)
    @Import({
        ContractOcrLegacyClaimRecorder.class,
        ContractOcrLegacyCallbackRecorder.class,
        ContractOcrLegacyPromotionAppender.class,
        ContractOcrKeyFactory.class,
        ContractOcrLegacyAttemptReconciler.class,
        ContractOcrLegacyPromotionRecorder.class,
        ContractOcrLegacyStoredDocumentWriter.class,
        ContractOcrLegacyActionAppender.class,
        ContractOcrJobReconciler.class
    })
    static class TestApplication {

        /** contract-ocr 작업과 contract-ocr 엔티티 감사가 같은 고정 시각을 쓴다. */
        @Bean(name = ContractOcrClockConfig.CONTRACT_OCR_CLOCK, defaultCandidate = false)
        Clock contractOcrClock() {
            return Clock.fixed(NOW, ZoneOffset.UTC);
        }
    }
}
