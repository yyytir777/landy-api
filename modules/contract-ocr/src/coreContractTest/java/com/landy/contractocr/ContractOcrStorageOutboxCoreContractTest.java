package com.landy.contractocr;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.BDDMockito.willThrow;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.LinkedHashMap;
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
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.junit.jupiter.Testcontainers;

import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;

import com.landy.contractocr.application.dto.ContractOcrStorageMessage;
import com.landy.contractocr.domain.entity.ContractOcrArtifactReference;
import com.landy.contractocr.domain.entity.ContractOcrDocument;
import com.landy.contractocr.global.config.ContractOcrClockConfig;
import com.landy.contractocr.global.exception.ContractStorageUnavailableException;
import com.landy.contractocr.implementation.ContractOcrStorageOutboxAppender;
import com.landy.contractocr.implementation.ContractOcrStorageOutboxRecorder;
import com.landy.contractocr.implementation.ContractOcrStorageProcessor;
import com.landy.contractocr.infra.persistence.ContractOcrDocumentRepository;
import com.landy.contractocr.infra.s3.ContractOcrPrefixPurger;
import com.landy.contractocr.infra.s3.ContractOcrRetentionTagger;
import com.landy.core.fixture.SharedPostgres;
import com.landy.core.global.config.JpaConfig;
import com.landy.core.rental.contract.application.dto.ContractStorageMessage;
import com.landy.core.rental.contract.domain.entity.ContractArtifactReference;
import com.landy.core.rental.contract.domain.entity.ContractDocument;
import com.landy.core.rental.contract.implementation.ContractStorageOutboxAppender;
import com.landy.core.rental.contract.implementation.ContractStorageOutboxRecorder;
import com.landy.core.rental.contract.implementation.ContractStorageProcessor;
import com.landy.core.rental.contract.infra.persistence.ContractDocumentRepository;
import com.landy.core.rental.contract.infra.s3.ContractArtifactRetentionTagger;
import com.landy.core.rental.contract.infra.s3.ContractStoredDocumentPurger;

/**
 * 사용자·관리자 storage outbox 파티션({@code attempt_public_id IS NULL})을 사용자 경로(core)와 contract-ocr가 함께 소비해도
 * 결과가 같은지 실제 PostgreSQL 스키마(Flyway, ddl validate)에서 대조한다.
 *
 * <p>두 모듈은 같은 행을 같은 선점 쿼리로 나눠 집으므로 어느 쪽이 적재하고 어느 쪽이 처리하든 같은 행이 남아야 한다. 같은
 * 시작 데이터로 한 번은 core가, 한 번은 contract-ocr가 같은 작업을 하게 한 뒤 세 테이블(문서·보관 문서·storage outbox)을 PK를
 * 뺀 전체 컬럼으로 비교한다. 두 모듈의 Clock은 같은 서울 시간대 고정 시각이라 감사 시각(KST)과 업무 시각(UTC)도 같아야 한다.
 */
@Testcontainers(disabledWithoutDocker = true)
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@ActiveProfiles("test")
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.NONE,
        classes = ContractOcrStorageOutboxCoreContractTest.InteropApplication.class,
        properties = {"spring.flyway.enabled=true", "spring.jpa.hibernate.ddl-auto=validate"})
class ContractOcrStorageOutboxCoreContractTest {

    private static final Instant NOW = Instant.parse("2026-09-29T00:00:00Z");
    private static final ZoneId SEOUL = ZoneId.of("Asia/Seoul");
    private static final LocalDateTime NOW_UTC = LocalDateTime.ofInstant(NOW, ZoneOffset.UTC);
    private static final LocalDateTime NOW_KST = LocalDateTime.ofInstant(NOW, SEOUL);
    private static final UUID DOCUMENT_ID = UUID.fromString("11111111-1111-1111-1111-111111111111");
    private static final UUID JOB_ID = UUID.fromString("22222222-2222-2222-2222-222222222222");
    private static final UUID ATTEMPT_ID = UUID.fromString("33333333-3333-3333-3333-333333333333");
    private static final String PREFIX = "temporary/users/7/jobs/" + JOB_ID + "/documents/" + DOCUMENT_ID + "/";
    private static final ContractOcrArtifactReference DRAFT =
            new ContractOcrArtifactReference(PREFIX + "review/revisions/2/abcd.json", "draft-v2", "ZHJhZnQ=");
    private static final ContractOcrArtifactReference SOURCE = new ContractOcrArtifactReference(
            PREFIX + "sources/44444444-4444-4444-4444-444444444444/original", "source-v1", "c291cmNl");
    private static final List<String> TABLES =
            List.of("contract_documents", "contract_stored_documents", "contract_storage_outbox");

    static final SharedPostgres.Database POSTGRES = SharedPostgres.newDatabase();

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
        registry.add("spring.datasource.driver-class-name", () -> "org.postgresql.Driver");
    }

    @Autowired
    ContractStorageOutboxAppender coreAppender;

    @Autowired
    ContractStorageOutboxRecorder coreRecorder;

    @Autowired
    ContractStorageProcessor coreProcessor;

    @Autowired
    ContractOcrStorageOutboxAppender contractOcrAppender;

    @Autowired
    ContractOcrStorageOutboxRecorder contractOcrRecorder;

    @Autowired
    ContractOcrStorageProcessor contractOcrProcessor;

    @Autowired
    TransactionTemplate transaction;

    @Autowired
    JdbcTemplate jdbc;

    @MockitoBean
    ContractArtifactRetentionTagger coreTagger;

    @MockitoBean
    ContractStoredDocumentPurger corePurger;

    @MockitoBean
    ContractOcrRetentionTagger contractOcrTagger;

    @MockitoBean
    ContractOcrPrefixPurger contractOcrPurger;

    @BeforeEach
    void clean() {
        reset(coreTagger, corePurger, contractOcrTagger, contractOcrPurger);
        cleanTables();
    }

    @Test
    @DisplayName("검수 draft 보존 작업은 어느 모듈이 적재해도 같은 행이다")
    void draftPromotionIsAppendedTheSameWay() {
        Map<String, List<Map<String, Object>>> core = scenario(
                this::storingDocument,
                () -> transaction.executeWithoutResult(status -> coreAppender.enqueueDraftPromotion(
                        DOCUMENT_ID, 2, core(DRAFT), List.of(core(SOURCE), core(DRAFT)))));
        Map<String, List<Map<String, Object>>> contractOcr = scenario(
                this::storingDocument,
                () -> transaction.executeWithoutResult(status ->
                        contractOcrAppender.enqueueDraftPromotion(DOCUMENT_ID, 2, DRAFT, List.of(SOURCE, DRAFT))));

        assertThat(contractOcr).isEqualTo(core);
        assertThat(contractOcr.get("contract_storage_outbox"))
                .singleElement()
                .satisfies(row -> assertThat(row)
                        .containsEntry("operation_key", "PROMOTE:DRAFT:" + DOCUMENT_ID + ":2:" + DRAFT.checksumSha256())
                        .containsEntry("status", "PENDING")
                        .containsEntry("available_at", java.sql.Timestamp.valueOf(NOW_UTC))
                        .containsEntry("created_at", java.sql.Timestamp.valueOf(NOW_KST)));
    }

    @Test
    @DisplayName("한 모듈이 적재한 draft 보존을 다른 모듈이 처리해도 같은 활성화 결과가 남는다")
    void promotionIsCompletedTheSameWayByEitherModule() {
        Map<String, List<Map<String, Object>>> coreProcessed = scenario(this::storingDocument, () -> {
            transaction.executeWithoutResult(
                    status -> contractOcrAppender.enqueueDraftPromotion(DOCUMENT_ID, 2, DRAFT, List.of(SOURCE, DRAFT)));
            List<ContractStorageMessage> messages = coreRecorder.claim(100);
            assertThat(messages).hasSize(1);
            messages.forEach(coreProcessor::execute);
            verify(coreTagger).markStored(List.of(core(SOURCE), core(DRAFT)));
        });
        Map<String, List<Map<String, Object>>> contractOcrProcessed = scenario(this::storingDocument, () -> {
            transaction.executeWithoutResult(status -> coreAppender.enqueueDraftPromotion(
                    DOCUMENT_ID, 2, core(DRAFT), List.of(core(SOURCE), core(DRAFT))));
            List<ContractOcrStorageMessage> messages = contractOcrRecorder.claim(100);
            assertThat(messages).hasSize(1);
            messages.forEach(contractOcrProcessor::execute);
            verify(contractOcrTagger).markStored(List.of(SOURCE, DRAFT));
        });

        assertThat(contractOcrProcessed).isEqualTo(coreProcessed);
        assertThat(single(contractOcrProcessed, "contract_stored_documents")).containsEntry("status", "ACTIVE");
        assertThat(single(contractOcrProcessed, "contract_documents"))
                .containsEntry("stored_document_status", "ACTIVE")
                .containsEntry("row_version", 1L)
                .containsEntry("updated_at", java.sql.Timestamp.valueOf(NOW_KST));
        assertThat(single(contractOcrProcessed, "contract_storage_outbox"))
                .containsEntry("status", "SUCCEEDED")
                .containsEntry("attempts", 1)
                .containsEntry("completed_at", java.sql.Timestamp.valueOf(NOW_UTC));
    }

    @Test
    @DisplayName("사용자 경로가 적재한 원본 보존(draft 없음)을 contract-ocr가 처리해도 작업 성공만 같은 값으로 남긴다")
    void sourcePromotionFromTheUserPathIsCompletedTheSameWay() {
        Map<String, List<Map<String, Object>>> coreProcessed = scenario(this::storingDocument, () -> {
            transaction.executeWithoutResult(
                    status -> coreAppender.enqueueSourcePromotion(JOB_ID, DOCUMENT_ID, List.of(core(SOURCE))));
            coreRecorder.claim(100).forEach(coreProcessor::execute);
        });
        Map<String, List<Map<String, Object>>> contractOcrProcessed = scenario(this::storingDocument, () -> {
            transaction.executeWithoutResult(
                    status -> coreAppender.enqueueSourcePromotion(JOB_ID, DOCUMENT_ID, List.of(core(SOURCE))));
            contractOcrRecorder.claim(100).forEach(contractOcrProcessor::execute);
            verify(contractOcrTagger).markStored(List.of(SOURCE));
        });

        assertThat(contractOcrProcessed).isEqualTo(coreProcessed);
        assertThat(single(contractOcrProcessed, "contract_stored_documents")).containsEntry("status", "STORING");
        assertThat(single(contractOcrProcessed, "contract_storage_outbox"))
                .containsEntry("operation_key", "PROMOTE:SOURCES:" + DOCUMENT_ID)
                .containsEntry("job_public_id", JOB_ID)
                .containsEntry("status", "SUCCEEDED");
    }

    @Test
    @DisplayName("문서 경로 삭제 적재는 어느 모듈이 해도 보관 행·두 파티션의 보존 작업·삭제 작업을 같게 바꾼다")
    void purgeIsAppendedTheSameWay() {
        Map<String, List<Map<String, Object>>> core = scenario(
                this::activeDocumentWithPendingWork,
                () -> transaction.executeWithoutResult(status -> coreAppender.enqueuePurge(DOCUMENT_ID, PREFIX)));
        Map<String, List<Map<String, Object>>> contractOcr = scenario(
                this::activeDocumentWithPendingWork,
                () -> transaction.executeWithoutResult(
                        status -> contractOcrAppender.enqueuePurge(DOCUMENT_ID, PREFIX)));

        assertThat(contractOcr).isEqualTo(core);
        assertThat(single(contractOcr, "contract_stored_documents")).containsEntry("status", "DELETING");
        assertThat(contractOcr.get("contract_storage_outbox"))
                .filteredOn(row -> "PROMOTE_ARTIFACTS".equals(row.get("operation_type")))
                .hasSize(3)
                .allSatisfy(row -> assertThat(row).containsEntry("deleted_at", java.sql.Timestamp.valueOf(NOW_KST)));
        assertThat(contractOcr.get("contract_storage_outbox"))
                .filteredOn(row -> "PURGE_PREFIX".equals(row.get("operation_type")))
                .singleElement()
                .satisfies(row -> assertThat(row)
                        .containsEntry("operation_key", "PURGE:" + DOCUMENT_ID)
                        .containsEntry(
                                "payload_json",
                                "{\"documentId\":\"" + DOCUMENT_ID + "\",\"prefix\":\"" + PREFIX + "\"}"));
    }

    @Test
    @DisplayName("기존 삭제 작업이 있으면 어느 모듈이든 미완료 작업만 즉시 다시 열고 완료된 삭제는 그대로 둔다")
    void existingPurgeIsRequeuedTheSameWay() {
        for (String existingStatus : List.of("FAILED", "PROCESSING", "SUCCEEDED")) {
            Runnable fixture = () -> {
                activeDocumentWithPendingWork();
                insertOutbox("PURGE:" + DOCUMENT_ID, "PURGE_PREFIX", existingStatus, null, NOW_UTC.plusMinutes(5));
            };
            Map<String, List<Map<String, Object>>> core = scenario(
                    fixture,
                    () -> transaction.executeWithoutResult(status -> coreAppender.enqueuePurge(DOCUMENT_ID, PREFIX)));
            Map<String, List<Map<String, Object>>> contractOcr = scenario(
                    fixture,
                    () -> transaction.executeWithoutResult(
                            status -> contractOcrAppender.enqueuePurge(DOCUMENT_ID, PREFIX)));

            assertThat(contractOcr).as(existingStatus).isEqualTo(core);
        }
    }

    @Test
    @DisplayName("한 모듈이 적재한 문서 경로 삭제를 다른 모듈이 처리해도 같은 삭제 완료 결과가 남는다")
    void purgeIsCompletedTheSameWayByEitherModule() {
        Map<String, List<Map<String, Object>>> coreProcessed = scenario(this::activeDocumentWithPendingWork, () -> {
            transaction.executeWithoutResult(status -> contractOcrAppender.enqueuePurge(DOCUMENT_ID, PREFIX));
            coreRecorder.claim(100).forEach(coreProcessor::execute);
            verify(corePurger).purge(PREFIX);
        });
        Map<String, List<Map<String, Object>>> contractOcrProcessed =
                scenario(this::activeDocumentWithPendingWork, () -> {
                    transaction.executeWithoutResult(status -> coreAppender.enqueuePurge(DOCUMENT_ID, PREFIX));
                    contractOcrRecorder.claim(100).forEach(contractOcrProcessor::execute);
                    verify(contractOcrPurger).purge(PREFIX);
                });

        assertThat(contractOcrProcessed).isEqualTo(coreProcessed);
        assertThat(single(contractOcrProcessed, "contract_stored_documents"))
                .containsEntry("deleted_at", java.sql.Timestamp.valueOf(NOW_KST));
        assertThat(single(contractOcrProcessed, "contract_documents")).containsEntry("stored_document_status", null);
    }

    @Test
    @DisplayName("저장소 장애는 어느 모듈이 처리해도 같은 오류 이름·메시지·backoff로 기록된다")
    void storageFailureIsRecordedTheSameWay() {
        RuntimeException cause = new RuntimeException("S3 down");
        Map<String, List<Map<String, Object>>> core = scenario(this::storingDocument, () -> {
            willThrow(new com.landy.usecases.rental.contract.application.ContractStorageUnavailableException(
                            Duration.ofSeconds(5), cause))
                    .given(coreTagger)
                    .markStored(anyList());
            transaction.executeWithoutResult(
                    status -> coreAppender.enqueueDraftPromotion(DOCUMENT_ID, 2, core(DRAFT), List.of(core(DRAFT))));
            coreRecorder.claim(100).forEach(coreProcessor::execute);
        });
        Map<String, List<Map<String, Object>>> contractOcr = scenario(this::storingDocument, () -> {
            willThrow(new ContractStorageUnavailableException(Duration.ofSeconds(5), cause))
                    .given(contractOcrTagger)
                    .markStored(anyList());
            transaction.executeWithoutResult(
                    status -> contractOcrAppender.enqueueDraftPromotion(DOCUMENT_ID, 2, DRAFT, List.of(DRAFT)));
            contractOcrRecorder.claim(100).forEach(contractOcrProcessor::execute);
        });

        assertThat(contractOcr).isEqualTo(core);
        assertThat(single(contractOcr, "contract_storage_outbox"))
                .containsEntry("status", "FAILED")
                .containsEntry("attempts", 1)
                .containsEntry("last_error_code", "ContractStorageUnavailableException")
                .containsEntry("last_error_message", "계약서 저장소를 일시적으로 사용할 수 없습니다.")
                .containsEntry("available_at", java.sql.Timestamp.valueOf(NOW_UTC.plusSeconds(30)));
    }

    @Test
    @DisplayName("선점은 어느 모듈이 해도 같은 방치 작업을 회수하고 같은 수동 보존을 다시 열며 같은 행을 같은 순서로 집는다")
    void claimRecoversReopensAndSelectsTheSameRows() {
        List<String> coreClaimed = new java.util.ArrayList<>();
        List<String> contractOcrClaimed = new java.util.ArrayList<>();
        Map<String, List<Map<String, Object>>> core = scenario(
                this::claimFixture,
                () -> coreRecorder.claim(100).forEach(message -> coreClaimed.add(operationKey(message.id()))));
        Map<String, List<Map<String, Object>>> contractOcr = scenario(
                this::claimFixture,
                () -> contractOcrRecorder
                        .claim(100)
                        .forEach(message -> contractOcrClaimed.add(operationKey(message.id()))));

        assertThat(contractOcr).isEqualTo(core);
        assertThat(contractOcrClaimed)
                .isEqualTo(coreClaimed)
                .containsExactly(
                        "PROMOTE:SOURCES:stale",
                        "PROMOTE:DRAFT:" + DOCUMENT_ID + ":2:" + DRAFT.checksumSha256(),
                        "PURGE:ready");
        verifyNoInteractions(coreTagger, contractOcrTagger);
    }

    // 사용자 경로가 제출한 문서와, 관리자가 새 draft revision을 보존 대기로 올린 보관 행이다.
    private void storingDocument() {
        insertDocument("STORING");
        insertStored("STORING", DRAFT);
    }

    // 활성 보관본에 두 파티션의 대기 중 보존 작업이 남은 문서다. 반려·탈퇴의 삭제 적재가 모두 끊어야 한다.
    private void activeDocumentWithPendingWork() {
        insertDocument("ACTIVE");
        insertStored("ACTIVE", DRAFT);
        insertOutbox("PROMOTE:SOURCES:" + DOCUMENT_ID, "PROMOTE_ARTIFACTS", "FAILED", null, NOW_UTC.plusMinutes(1));
        insertOutbox("PROMOTE:DRAFT:" + DOCUMENT_ID + ":1:b2xk", "PROMOTE_ARTIFACTS", "PENDING", null, NOW_UTC);
        insertOutbox("PROMOTE:" + ATTEMPT_ID, "PROMOTE_ARTIFACTS", "PENDING", ATTEMPT_ID, NOW_UTC);
    }

    // 선점 대상: 방치된 PROCESSING(15분 초과)은 회수돼 집히고, 구버전이 활성화 없이 끝낸 현재 draft 보존은 다시 열려 집힌다.
    private void claimFixture() {
        storingDocument();
        insertOutbox("PROMOTE:SOURCES:stale", "PROMOTE_ARTIFACTS", "PROCESSING", null, NOW_UTC.minusHours(1));
        jdbc.update(
                "update contract_storage_outbox set last_attempted_at = ?, created_at = ? where operation_key = ?",
                NOW_UTC.minusMinutes(16),
                NOW_KST.minusMinutes(30),
                "PROMOTE:SOURCES:stale");
        insertOutbox("PROMOTE:SOURCES:fresh", "PROMOTE_ARTIFACTS", "PROCESSING", null, NOW_UTC.minusHours(1));
        jdbc.update(
                "update contract_storage_outbox set last_attempted_at = ? where operation_key = ?",
                NOW_UTC.minusMinutes(1),
                "PROMOTE:SOURCES:fresh");
        insertOutbox("PROMOTE:attempt-stale", "PROMOTE_ARTIFACTS", "PROCESSING", ATTEMPT_ID, NOW_UTC.minusHours(1));
        jdbc.update(
                "update contract_storage_outbox set last_attempted_at = ? where operation_key = ?",
                NOW_UTC.minusMinutes(16),
                "PROMOTE:attempt-stale");
        insertOutbox(
                "PROMOTE:DRAFT:" + DOCUMENT_ID + ":2:" + DRAFT.checksumSha256(),
                "PROMOTE_ARTIFACTS",
                "SUCCEEDED",
                null,
                NOW_UTC.minusHours(1));
        jdbc.update(
                "update contract_storage_outbox set created_at = ? where operation_key = ?",
                NOW_KST.minusMinutes(20),
                "PROMOTE:DRAFT:" + DOCUMENT_ID + ":2:" + DRAFT.checksumSha256());
        insertOutbox("PURGE:ready", "PURGE_PREFIX", "FAILED", null, NOW_UTC.minusSeconds(1));
        insertOutbox("PURGE:later", "PURGE_PREFIX", "FAILED", null, NOW_UTC.plusSeconds(1));
        insertOutbox("PROMOTE:attempt-ready", "PROMOTE_ARTIFACTS", "PENDING", ATTEMPT_ID, NOW_UTC.minusSeconds(1));
    }

    /** 표를 비우고 시작 데이터를 만든 뒤 작업을 실행하고, PK를 뺀 세 테이블의 전체 행을 돌려준다. */
    private Map<String, List<Map<String, Object>>> scenario(Runnable fixture, Runnable action) {
        cleanTables();
        clearInvocations(coreTagger, corePurger, contractOcrTagger, contractOcrPurger);
        fixture.run();
        action.run();
        Map<String, List<Map<String, Object>>> snapshot = new LinkedHashMap<>();
        for (String table : TABLES) {
            snapshot.put(table, rows(table));
        }
        return snapshot;
    }

    private List<Map<String, Object>> rows(String table) {
        String orderBy = "contract_storage_outbox".equals(table) ? "operation_key" : "document_public_id";
        return ContractOcrTableSnapshots.rows(jdbc, table, orderBy);
    }

    private static Map<String, Object> single(Map<String, List<Map<String, Object>>> snapshot, String table) {
        assertThat(snapshot.get(table)).hasSize(1);
        return snapshot.get(table).getFirst();
    }

    private String operationKey(Long id) {
        return jdbc.queryForObject(
                "select operation_key from contract_storage_outbox where contract_ocr_storage_outbox_id = ?",
                String.class,
                id);
    }

    private void cleanTables() {
        jdbc.update("delete from contract_storage_outbox");
        jdbc.update("delete from contract_stored_documents");
        jdbc.update("delete from contract_documents");
    }

    private void insertDocument(String storedStatus) {
        LocalDateTime created = NOW_KST.minusMinutes(10);
        jdbc.update("""
                insert into contract_documents
                    (document_public_id, job_public_id, user_id, property_id, document_index, analysis_status,
                     decision_status, stored_document_status, draft_revision, warning_count, row_version,
                     created_at, updated_at)
                values (?, ?, 7, 11, 0, 'REVIEW_REQUIRED', 'PENDING', ?, 2, 0, 0, ?, ?)
                """, DOCUMENT_ID, JOB_ID, storedStatus, created, created);
    }

    private void insertStored(String status, ContractOcrArtifactReference draft) {
        LocalDateTime created = NOW_KST.minusMinutes(10);
        jdbc.update(
                """
                insert into contract_stored_documents
                    (document_public_id, user_id, property_id, s3_prefix, status, draft_key, draft_version_id,
                     draft_checksum_sha256, draft_revision, warning_count, created_at, updated_at)
                values (?, 7, 11, ?, ?, ?, ?, ?, 2, 0, ?, ?)
                """,
                DOCUMENT_ID,
                PREFIX,
                status,
                draft.key(),
                draft.versionId(),
                draft.checksumSha256(),
                created,
                created);
    }

    private void insertOutbox(String key, String type, String status, UUID attemptId, LocalDateTime availableAt) {
        LocalDateTime created = NOW_KST.minusMinutes(5);
        jdbc.update(
                """
                insert into contract_storage_outbox
                    (operation_key, operation_type, status, job_public_id, document_public_id, attempt_public_id,
                     payload_json, available_at, attempts, created_at, updated_at)
                values (?, ?, ?, ?, ?, ?, '{}', ?, 1, ?, ?)
                """,
                key,
                type,
                status,
                attemptId == null ? null : JOB_ID,
                DOCUMENT_ID,
                attemptId,
                availableAt,
                created,
                created);
    }

    private static ContractArtifactReference core(ContractOcrArtifactReference reference) {
        return new ContractArtifactReference(reference.key(), reference.versionId(), reference.checksumSha256());
    }

    @SpringBootConfiguration
    @EnableAutoConfiguration
    @EntityScan(basePackageClasses = {ContractOcrDocument.class, ContractDocument.class})
    @EnableJpaRepositories(basePackageClasses = {ContractOcrDocumentRepository.class, ContractDocumentRepository.class})
    @Import({
        JpaConfig.class,
        ContractStorageOutboxAppender.class,
        ContractStorageOutboxRecorder.class,
        ContractStorageProcessor.class,
        ContractOcrStorageOutboxAppender.class,
        ContractOcrStorageOutboxRecorder.class,
        ContractOcrStorageProcessor.class
    })
    static class InteropApplication {

        /** 사용자 경로가 타입으로 주입받는 Clock이다. 감사 시각(KST)과 업무 시각(UTC)이 갈라지도록 서울 시간대로 둔다. */
        @Bean
        Clock clock() {
            return Clock.fixed(NOW, SEOUL);
        }

        @Bean(name = ContractOcrClockConfig.CONTRACT_OCR_CLOCK, defaultCandidate = false)
        Clock contractOcrClock() {
            return Clock.fixed(NOW, SEOUL);
        }

        @Bean
        MeterRegistry meterRegistry() {
            return new SimpleMeterRegistry();
        }

        @Bean
        TransactionTemplate transactionTemplate(PlatformTransactionManager transactionManager) {
            return new TransactionTemplate(transactionManager);
        }
    }
}
