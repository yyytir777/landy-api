package com.landy.contractocr;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.BDDMockito.willThrow;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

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

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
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
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.junit.jupiter.Testcontainers;

import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;

import com.landy.contractocr.application.dto.ContractOcrStorageMessage;
import com.landy.contractocr.domain.entity.ContractOcrArtifactReference;
import com.landy.contractocr.domain.entity.ContractOcrDocument;
import com.landy.contractocr.domain.event.ContractOcrStorageReadyEvent;
import com.landy.contractocr.fixture.ContractOcrSharedPostgres;
import com.landy.contractocr.global.config.ContractOcrClockConfig;
import com.landy.contractocr.global.exception.ContractStorageUnavailableException;
import com.landy.contractocr.implementation.ContractOcrMetrics;
import com.landy.contractocr.implementation.ContractOcrStorageOutboxAppender;
import com.landy.contractocr.implementation.ContractOcrStorageOutboxRecorder;
import com.landy.contractocr.implementation.ContractOcrStorageProcessor;
import com.landy.contractocr.infra.persistence.ContractOcrDocumentRepository;
import com.landy.contractocr.infra.s3.ContractOcrPrefixPurger;
import com.landy.contractocr.infra.s3.ContractOcrRetentionTagger;

/**
 * 사용자·관리자 storage outbox 파티션({@code attempt_public_id IS NULL})의 적재·선점·완료·실패가 실제 PostgreSQL 스키마에서
 * 사용자 경로와 같은 행·시각 의미(업무 시각 UTC, 감사 시각 KST)를 남기는지 확인한다. 사용자 경로의 행은 JDBC로 만든다.
 */
@Testcontainers(disabledWithoutDocker = true)
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@ActiveProfiles("test")
@RecordApplicationEvents
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.NONE,
        classes = ContractOcrStoragePostgresTest.TestApplication.class,
        properties = {
            "spring.config.import=classpath:landy-runtime.yml,classpath:contract-ocr-test.yml",
            "spring.flyway.enabled=true",
            "spring.jpa.hibernate.ddl-auto=validate"
        })
class ContractOcrStoragePostgresTest {

    // 감사 시각(KST)과 업무 시각(UTC)이 다른 값으로 드러나도록 서울 시간대의 고정 시각을 쓴다.
    private static final Instant NOW = Instant.parse("2026-09-29T00:00:00Z");
    private static final ZoneId SEOUL = ZoneId.of("Asia/Seoul");
    private static final LocalDateTime NOW_UTC = LocalDateTime.ofInstant(NOW, ZoneOffset.UTC);
    private static final LocalDateTime NOW_KST = LocalDateTime.ofInstant(NOW, SEOUL);
    private static final ContractOcrArtifactReference DRAFT =
            new ContractOcrArtifactReference("draft-key", "draft-v1", "c2hhLWRyYWZ0");
    private static final ContractOcrArtifactReference SOURCE =
            new ContractOcrArtifactReference("source-key", "source-v1", "c2hhLXNvdXJjZQ==");

    static final ContractOcrSharedPostgres.Database POSTGRES = ContractOcrSharedPostgres.newDatabase();

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
        registry.add("spring.datasource.driver-class-name", () -> "org.postgresql.Driver");
    }

    @Autowired
    ContractOcrStorageOutboxAppender appender;

    @Autowired
    ContractOcrStorageOutboxRecorder recorder;

    @Autowired
    ContractOcrStorageProcessor processor;

    @Autowired
    ContractOcrDocumentRepository documents;

    @Autowired
    MeterRegistry meterRegistry;

    @Autowired
    TransactionTemplate transaction;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    ApplicationEvents events;

    @MockitoBean
    ContractOcrRetentionTagger tagger;

    @MockitoBean
    ContractOcrPrefixPurger purger;

    private final UUID jobId = UUID.randomUUID();
    private final UUID documentId = UUID.randomUUID();
    private final String prefix = "temporary/users/7/jobs/" + jobId + "/documents/" + documentId + "/";

    @BeforeEach
    void clean() {
        jdbc.update("delete from contract_storage_outbox");
        jdbc.update("delete from contract_stored_documents");
        jdbc.update("delete from contract_documents");
    }

    @Test
    @DisplayName("draft 보존 작업은 사용자 경로와 같은 작업 키·payload·시각으로 적재하고 커밋 뒤 회수를 깨운다")
    void enqueueDraftPromotionWritesTheSharedFormat() {
        transaction.executeWithoutResult(
                status -> appender.enqueueDraftPromotion(documentId, 3, DRAFT, List.of(SOURCE, DRAFT)));

        Map<String, Object> row = outboxByKey("PROMOTE:DRAFT:" + documentId + ":3:" + DRAFT.checksumSha256());
        assertThat(row)
                .containsEntry("operation_type", "PROMOTE_ARTIFACTS")
                .containsEntry("status", "PENDING")
                .containsEntry("job_public_id", null)
                .containsEntry("attempt_public_id", null)
                .containsEntry("document_public_id", documentId)
                .containsEntry("attempts", 0)
                .containsEntry("available_at", Timestamp.valueOf(NOW_UTC))
                .containsEntry("created_at", Timestamp.valueOf(NOW_KST))
                .containsEntry("updated_at", Timestamp.valueOf(NOW_KST))
                .containsEntry("deleted_at", null);
        assertThat(row.get("payload_json"))
                .isEqualTo("{\"documentId\":\"" + documentId + "\",\"draft\":{\"key\":\"draft-key\","
                        + "\"versionId\":\"draft-v1\",\"checksumSha256\":\"c2hhLWRyYWZ0\"},\"warningCount\":0,"
                        + "\"completeAnalysis\":false,\"references\":[{\"key\":\"source-key\",\"versionId\":"
                        + "\"source-v1\",\"checksumSha256\":\"c2hhLXNvdXJjZQ==\"},{\"key\":\"draft-key\","
                        + "\"versionId\":\"draft-v1\",\"checksumSha256\":\"c2hhLWRyYWZ0\"}]}");
        assertThat(events.stream(ContractOcrStorageReadyEvent.class)).hasSize(1);
    }

    @ParameterizedTest
    @ValueSource(strings = {"ACTIVE", "STORING"})
    @DisplayName("반려 원본 보존은 이전 초안을 숨기고 미완료 승격을 끊으며 원본만 멱등 보존한다")
    void rejectionRetiresTheDraftAndPreservesOnlySources(String storedStatus) {
        insertStored(storedStatus, DRAFT);
        Long draft = insertOutbox("PROMOTE:DRAFT:" + documentId + ":1:x", "PROMOTE_ARTIFACTS", "PENDING", null);
        Long attempt =
                insertOutbox("PROMOTE:" + UUID.randomUUID(), "PROMOTE_ARTIFACTS", "PROCESSING", UUID.randomUUID());

        transaction.executeWithoutResult(
                status -> appender.preserveRejectedSources(jobId, documentId, List.of(SOURCE)));
        transaction.executeWithoutResult(
                status -> appender.preserveRejectedSources(jobId, documentId, List.of(SOURCE)));

        assertThat(jdbc.queryForObject(
                        "select deleted_at from contract_stored_documents where document_public_id = ?",
                        Timestamp.class,
                        documentId))
                .isEqualTo(Timestamp.valueOf(NOW_KST));
        assertThat(outboxById(draft)).containsEntry("deleted_at", Timestamp.valueOf(NOW_KST));
        assertThat(outboxById(attempt)).containsEntry("deleted_at", Timestamp.valueOf(NOW_KST));
        Map<String, Object> source = outboxByKey("PROMOTE:SOURCES:" + documentId);
        assertThat(source)
                .containsEntry("job_public_id", jobId)
                .containsEntry("attempt_public_id", null)
                .containsEntry("status", "PENDING")
                .containsEntry("deleted_at", null);
        assertThat(source.get("payload_json"))
                .isEqualTo(
                        "{\"documentId\":\"" + documentId
                                + "\",\"warningCount\":0,\"completeAnalysis\":false,\"references\":[{\"key\":\"source-key\",\"versionId\":\"source-v1\",\"checksumSha256\":\"c2hhLXNvdXJjZQ==\"}]}");
        assertThat(jdbc.queryForObject(
                        "select count(*) from contract_storage_outbox where operation_key = ?",
                        Integer.class,
                        "PROMOTE:SOURCES:" + documentId))
                .isEqualTo(1);
        assertThat(jdbc.queryForObject(
                        "select count(*) from contract_storage_outbox where operation_type = 'PURGE_PREFIX'",
                        Integer.class))
                .isZero();
    }

    @Test
    @DisplayName("반려는 제출 때 이미 적재한 원본 보존 작업을 취소하거나 중복 생성하지 않는다")
    void rejectionKeepsTheSubmittedSourcePromotion() {
        Long source = insertOutbox("PROMOTE:SOURCES:" + documentId, "PROMOTE_ARTIFACTS", "FAILED", null);
        transaction.executeWithoutResult(
                status -> appender.preserveRejectedSources(jobId, documentId, List.of(SOURCE)));
        assertThat(outboxById(source)).containsEntry("status", "FAILED").containsEntry("deleted_at", null);
        assertThat(jdbc.queryForObject("select count(*) from contract_storage_outbox", Integer.class))
                .isEqualTo(1);
    }

    @ParameterizedTest
    @ValueSource(strings = {"PENDING", "PROCESSING", "FAILED", "SUCCEEDED"})
    @DisplayName("반려 재요청은 기존 삭제 작업의 목적을 추정해 취소하거나 원본 보존을 되살리지 않는다")
    void rejectionDoesNotUndoAnExistingPurge(String purgeStatus) {
        Long purge = insertOutbox("PURGE:" + documentId, "PURGE_PREFIX", purgeStatus, null);
        transaction.executeWithoutResult(
                status -> appender.preserveRejectedSources(jobId, documentId, List.of(SOURCE)));
        assertThat(outboxById(purge)).containsEntry("status", purgeStatus).containsEntry("deleted_at", null);
        assertThat(jdbc.queryForObject("select count(*) from contract_storage_outbox", Integer.class))
                .isEqualTo(1);
        assertThat(events.stream(ContractOcrStorageReadyEvent.class)).isEmpty();
    }

    @Test
    @DisplayName("삭제 적재는 보관 행을 삭제 중으로 바꾸고 두 파티션의 보존 작업을 끊은 뒤 문서 경로 삭제를 적재한다")
    void enqueuePurgeStopsPromotionsAndAddsPurge() {
        insertStored("STORING", null);
        Long userPromotion = insertOutbox("PROMOTE:DRAFT:" + documentId + ":1:x", "PROMOTE_ARTIFACTS", "PENDING", null);
        Long attemptPromotion =
                insertOutbox("PROMOTE:" + UUID.randomUUID(), "PROMOTE_ARTIFACTS", "FAILED", UUID.randomUUID());

        transaction.executeWithoutResult(status -> appender.enqueuePurge(documentId, prefix));

        assertThat(jdbc.queryForMap(
                        "select status, updated_at, deleted_at from contract_stored_documents"
                                + " where document_public_id = ?",
                        documentId))
                .containsEntry("status", "DELETING")
                .containsEntry("updated_at", Timestamp.valueOf(NOW_KST))
                .containsEntry("deleted_at", null);
        assertThat(outboxById(userPromotion)).containsEntry("deleted_at", Timestamp.valueOf(NOW_KST));
        assertThat(outboxById(attemptPromotion)).containsEntry("deleted_at", Timestamp.valueOf(NOW_KST));
        Map<String, Object> purge = outboxByKey("PURGE:" + documentId);
        assertThat(purge)
                .containsEntry("operation_type", "PURGE_PREFIX")
                .containsEntry("status", "PENDING")
                .containsEntry("job_public_id", null)
                .containsEntry("attempt_public_id", null)
                .containsEntry("available_at", Timestamp.valueOf(NOW_UTC))
                .containsEntry("payload_json", "{\"documentId\":\"" + documentId + "\",\"prefix\":\"" + prefix + "\"}");
        assertThat(events.stream(ContractOcrStorageReadyEvent.class)).hasSize(1);
    }

    @Test
    @DisplayName("기존 삭제 작업은 미완료면 즉시 재시도 가능하게 열고 완료된 삭제는 되돌리지 않는다")
    void enqueuePurgeRequeuesExistingPurge() {
        Long failed = insertOutbox("PURGE:" + documentId, "PURGE_PREFIX", "FAILED", null);
        jdbc.update(
                "update contract_storage_outbox set available_at = ? where contract_ocr_storage_outbox_id = ?",
                NOW_UTC.plusMinutes(10),
                failed);
        UUID completedDocument = UUID.randomUUID();
        Long succeeded = insertOutbox("PURGE:" + completedDocument, "PURGE_PREFIX", "SUCCEEDED", null);

        transaction.executeWithoutResult(status -> {
            appender.enqueuePurge(documentId, prefix);
            appender.enqueuePurge(completedDocument, prefix);
        });

        assertThat(outboxById(failed))
                .containsEntry("status", "FAILED")
                .containsEntry("available_at", Timestamp.valueOf(NOW_UTC));
        assertThat(outboxById(succeeded)).containsEntry("status", "SUCCEEDED");
        assertThat(jdbc.queryForObject("select count(*) from contract_storage_outbox", Long.class))
                .isEqualTo(2L);
        assertThat(events.stream(ContractOcrStorageReadyEvent.class)).hasSize(2);
    }

    @Test
    @DisplayName("선점은 방치된 작업을 회수하고 이전 버전이 활성화 없이 끝낸 수동 보존을 다시 열며 사용자·관리자 파티션만 집는다")
    void claimRecoversStaleReopensAndSkipsAttemptPartition() {
        insertStored("STORING", DRAFT);
        jdbc.update("update contract_stored_documents set draft_revision = 2 where document_public_id = ?", documentId);
        Long reopened = insertOutbox(
                "PROMOTE:DRAFT:" + documentId + ":2:" + DRAFT.checksumSha256(), "PROMOTE_ARTIFACTS", "SUCCEEDED", null);
        Long stale = insertOutbox("PURGE:" + UUID.randomUUID(), "PURGE_PREFIX", "PROCESSING", null);
        jdbc.update(
                "update contract_storage_outbox set last_attempted_at = ?, created_at = ?"
                        + " where contract_ocr_storage_outbox_id = ?",
                NOW_UTC.minusMinutes(16),
                NOW_KST.minusSeconds(30),
                stale);
        Long fresh = insertOutbox("PURGE:" + UUID.randomUUID(), "PURGE_PREFIX", "PROCESSING", null);
        jdbc.update(
                "update contract_storage_outbox set last_attempted_at = ? where contract_ocr_storage_outbox_id = ?",
                NOW_UTC.minusMinutes(14),
                fresh);
        Long attempt = insertOutbox("PROMOTE:" + UUID.randomUUID(), "PROMOTE_ARTIFACTS", "PENDING", UUID.randomUUID());

        List<ContractOcrStorageMessage> claimed = recorder.claim(1);

        assertThat(claimed).extracting(ContractOcrStorageMessage::id).containsExactly(reopened);
        assertThat(outboxById(reopened))
                .containsEntry("status", "PROCESSING")
                .containsEntry("last_attempted_at", Timestamp.valueOf(NOW_UTC))
                .containsEntry("available_at", Timestamp.valueOf(NOW_UTC))
                .containsEntry("updated_at", Timestamp.valueOf(NOW_KST));
        // 방치 회수·재개는 재시도 가능 시각을 UTC로, 갱신 시각을 엔티티 감사와 같은 KST로 쓴다.
        assertThat(outboxById(stale))
                .containsEntry("status", "FAILED")
                .containsEntry("available_at", Timestamp.valueOf(NOW_UTC))
                .containsEntry("updated_at", Timestamp.valueOf(NOW_KST));
        assertThat(outboxById(fresh)).containsEntry("status", "PROCESSING");
        assertThat(outboxById(attempt)).containsEntry("status", "PENDING");
        assertThat(recorder.claim(10)).extracting(ContractOcrStorageMessage::id).containsExactly(stale);
    }

    @Test
    @DisplayName("보존을 마친 draft가 보관 행의 현재 draft와 같으면 보관본과 문서를 활성화하고 작업을 성공으로 끝낸다")
    void completePromotionActivatesMatchingDraft() {
        insertDocument();
        insertStored("STORING", DRAFT);
        transaction.executeWithoutResult(
                status -> appender.enqueueDraftPromotion(documentId, 1, DRAFT, List.of(SOURCE, DRAFT)));
        ContractOcrStorageMessage message = recorder.claim(10).getFirst();

        processor.execute(message);

        verify(tagger).markStored(List.of(SOURCE, DRAFT));
        assertThat(jdbc.queryForMap(
                        "select status, warning_count from contract_stored_documents where document_public_id = ?",
                        documentId))
                .containsEntry("status", "ACTIVE")
                .containsEntry("warning_count", 0);
        assertThat(jdbc.queryForMap(
                        "select stored_document_status, row_version from contract_documents"
                                + " where document_public_id = ?",
                        documentId))
                .containsEntry("stored_document_status", "ACTIVE")
                .containsEntry("row_version", 1L);
        assertThat(outboxById(message.id()))
                .containsEntry("status", "SUCCEEDED")
                .containsEntry("attempts", 1)
                .containsEntry("completed_at", Timestamp.valueOf(NOW_UTC))
                .containsEntry("last_error_code", null);
    }

    @Test
    @DisplayName("더 최신 draft가 저장됐거나 원본 보존이면 보관본을 바꾸지 않고 작업만 성공으로 끝낸다")
    void completePromotionIgnoresOutdatedDraft() {
        insertDocument();
        insertStored("STORING", new ContractOcrArtifactReference("newer", "v9", "bmV3ZXI="));
        transaction.executeWithoutResult(status -> appender.enqueueDraftPromotion(documentId, 1, DRAFT, List.of()));
        ContractOcrStorageMessage message = recorder.claim(10).getFirst();

        processor.execute(message);

        assertThat(jdbc.queryForObject(
                        "select status from contract_stored_documents where document_public_id = ?",
                        String.class,
                        documentId))
                .isEqualTo("STORING");
        assertThat(outboxById(message.id())).containsEntry("status", "SUCCEEDED");
    }

    @Test
    @DisplayName("문서 경로 삭제가 끝나면 보관 행을 KST 감사 시각으로 삭제 표시하고 문서의 보관 상태를 비운다")
    void completePurgeDeletesStoredAndClearsDocument() {
        insertDocument();
        jdbc.update(
                "update contract_documents set stored_document_status = 'ACTIVE' where document_public_id = ?",
                documentId);
        insertStored("ACTIVE", DRAFT);
        transaction.executeWithoutResult(status -> appender.enqueuePurge(documentId, prefix));
        ContractOcrStorageMessage message = recorder.claim(10).getFirst();

        processor.execute(message);

        verify(purger).purge(prefix);
        assertThat(jdbc.queryForMap(
                        "select status, deleted_at from contract_stored_documents where document_public_id = ?",
                        documentId))
                .containsEntry("status", "DELETING")
                .containsEntry("deleted_at", Timestamp.valueOf(NOW_KST));
        assertThat(jdbc.queryForObject(
                        "select stored_document_status from contract_documents where document_public_id = ?",
                        String.class,
                        documentId))
                .isNull();
        assertThat(outboxById(message.id())).containsEntry("status", "SUCCEEDED");
    }

    @Test
    @DisplayName("저장소 장애는 예외의 단순 클래스 이름·메시지와 30초 backoff로 실패를 기록한다")
    void failureRecordsSimpleClassNameAndBackoff() {
        transaction.executeWithoutResult(status -> appender.enqueuePurge(documentId, prefix));
        ContractOcrStorageMessage message = recorder.claim(10).getFirst();
        willThrow(new ContractStorageUnavailableException(Duration.ofSeconds(5), new IllegalStateException()))
                .given(purger)
                .purge(prefix);

        processor.execute(message);

        assertThat(outboxById(message.id()))
                .containsEntry("status", "FAILED")
                .containsEntry("attempts", 1)
                .containsEntry("last_attempted_at", Timestamp.valueOf(NOW_UTC))
                .containsEntry("available_at", Timestamp.valueOf(NOW_UTC.plusSeconds(30)))
                .containsEntry("last_error_code", "ContractStorageUnavailableException")
                .containsEntry("last_error_message", "계약서 저장소를 일시적으로 사용할 수 없습니다.");
    }

    @Test
    @DisplayName("이미 다른 경로가 옮겼거나 삭제 표시된 작업에는 늦은 완료·실패를 기록하지 않는다")
    void lateResultsDoNotTouchMovedOrDeletedWork() {
        Long deleted = insertOutbox("PURGE:" + documentId, "PURGE_PREFIX", "PROCESSING", null);
        jdbc.update(
                "update contract_storage_outbox set deleted_at = ? where contract_ocr_storage_outbox_id = ?",
                NOW_KST,
                deleted);
        Long succeeded = insertOutbox("PURGE:" + UUID.randomUUID(), "PURGE_PREFIX", "SUCCEEDED", null);

        recorder.recordFailure(deleted, "IllegalStateException", "late", Duration.ofSeconds(30));
        recorder.recordFailure(succeeded, "IllegalStateException", "late", Duration.ofSeconds(30));

        assertThat(outboxById(deleted)).containsEntry("status", "PROCESSING").containsEntry("attempts", 0);
        assertThat(outboxById(succeeded)).containsEntry("status", "SUCCEEDED").containsEntry("attempts", 0);
        assertThatThrownBy(() -> recorder.completePurge(
                        succeeded,
                        new com.landy.contractocr.application.dto.ContractOcrPrefixPurgeTask(documentId, prefix)))
                .isInstanceOf(IllegalStateException.class);
        verifyNoInteractions(tagger);
    }

    @Test
    @DisplayName("적체 지표는 조회 시점에 두 파티션의 미완료 작업 수와 가장 오래된 대기 시간(KST 감사 시각 기준)을 읽는다")
    void backlogMetricsReadTheDatabaseOnDemand() {
        assertThat(meterRegistry
                        .get("contract.ocr.storage.outbox.backlog")
                        .gauge()
                        .value())
                .isZero();
        assertThat(meterRegistry
                        .get("contract.ocr.storage.outbox.oldest.age.seconds")
                        .gauge()
                        .value())
                .isZero();
        Long oldest = insertOutbox("PURGE:" + documentId, "PURGE_PREFIX", "FAILED", null);
        jdbc.update(
                "update contract_storage_outbox set created_at = ? where contract_ocr_storage_outbox_id = ?",
                NOW_KST.minusSeconds(90),
                oldest);
        insertOutbox("PROMOTE:" + UUID.randomUUID(), "PROMOTE_ARTIFACTS", "PROCESSING", UUID.randomUUID());
        insertOutbox("PURGE:" + UUID.randomUUID(), "PURGE_PREFIX", "SUCCEEDED", null);

        assertThat(meterRegistry
                        .get("contract.ocr.storage.outbox.backlog")
                        .gauge()
                        .value())
                .isEqualTo(2.0);
        assertThat(meterRegistry
                        .get("contract.ocr.storage.outbox.oldest.age.seconds")
                        .gauge()
                        .value())
                .isEqualTo(90.0);

        jdbc.update("update contract_storage_outbox set created_at = ?", NOW_KST.plusSeconds(60));

        assertThat(meterRegistry
                        .get("contract.ocr.storage.outbox.oldest.age.seconds")
                        .gauge()
                        .value())
                .isZero();
    }

    private void insertDocument() {
        LocalDateTime created = NOW_KST.minusMinutes(10);
        jdbc.update("""
                insert into contract_documents
                    (document_public_id, job_public_id, user_id, property_id, document_index, analysis_status,
                     decision_status, stored_document_status, draft_revision, warning_count, row_version,
                     created_at, updated_at)
                values (?, ?, 7, 11, 0, 'REVIEW_REQUIRED', 'PENDING', 'STORING', 1, 0, 0, ?, ?)
                """, documentId, jobId, created, created);
    }

    private void insertStored(String status, ContractOcrArtifactReference draft) {
        LocalDateTime created = NOW_KST.minusMinutes(10);
        jdbc.update(
                """
                insert into contract_stored_documents
                    (document_public_id, user_id, property_id, s3_prefix, status, draft_key, draft_version_id,
                     draft_checksum_sha256, draft_revision, warning_count, created_at, updated_at)
                values (?, 7, 11, ?, ?, ?, ?, ?, 1, 0, ?, ?)
                """,
                documentId,
                prefix,
                status,
                draft == null ? null : draft.key(),
                draft == null ? null : draft.versionId(),
                draft == null ? null : draft.checksumSha256(),
                created,
                created);
    }

    private Long insertOutbox(String key, String type, String status, UUID attemptId) {
        LocalDateTime created = NOW_KST.minusMinutes(1);
        jdbc.update("""
                insert into contract_storage_outbox
                    (operation_key, operation_type, status, document_public_id, attempt_public_id, payload_json,
                     available_at, attempts, created_at, updated_at)
                values (?, ?, ?, ?, ?, '{}', ?, 0, ?, ?)
                """, key, type, status, documentId, attemptId, NOW_UTC.minusMinutes(1), created, created);
        return jdbc.queryForObject(
                "select contract_ocr_storage_outbox_id from contract_storage_outbox where operation_key = ?",
                Long.class,
                key);
    }

    private Map<String, Object> outboxByKey(String key) {
        return jdbc.queryForMap("select * from contract_storage_outbox where operation_key = ?", key);
    }

    private Map<String, Object> outboxById(Long id) {
        return jdbc.queryForMap("select * from contract_storage_outbox where contract_ocr_storage_outbox_id = ?", id);
    }

    @SpringBootConfiguration
    @EnableAutoConfiguration
    @EntityScan(basePackageClasses = ContractOcrDocument.class)
    @EnableJpaRepositories(basePackageClasses = ContractOcrDocumentRepository.class)
    @Import({
        ContractOcrStorageOutboxAppender.class,
        ContractOcrStorageOutboxRecorder.class,
        ContractOcrStorageProcessor.class,
        ContractOcrMetrics.class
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

        @Bean
        TransactionTemplate transactionTemplate(org.springframework.transaction.PlatformTransactionManager manager) {
            return new TransactionTemplate(manager);
        }
    }
}
