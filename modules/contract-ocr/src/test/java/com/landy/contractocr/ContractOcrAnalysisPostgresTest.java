package com.landy.contractocr;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.SpringBootConfiguration;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.persistence.autoconfigure.EntityScan;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.data.jpa.repository.config.EnableJpaRepositories;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.EnableAsync;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.junit.jupiter.Testcontainers;

import com.landy.contractocr.application.ContractOcrAnalysisInvoker;
import com.landy.contractocr.application.ContractOcrAnalysisTask;
import com.landy.contractocr.application.dto.ContractOcrClaimDecision;
import com.landy.contractocr.domain.entity.ContractOcrAnalysis;
import com.landy.contractocr.domain.type.ContractOcrAnalysisState;
import com.landy.contractocr.fixture.ContractOcrSharedPostgres;
import com.landy.contractocr.global.config.ContractOcrClockConfig;
import com.landy.contractocr.implementation.ContractOcrAnalysisManager;
import com.landy.contractocr.implementation.ContractOcrAnalysisProperties;
import com.landy.contractocr.implementation.ContractOcrAnalysisRetention;
import com.landy.contractocr.infra.ContractOcrAnalysisRequestedListener;
import com.landy.contractocr.infra.persistence.ContractOcrAnalysisRepository;
import com.landy.contractocr.infra.persistence.ContractOcrAnalysisRetentionRepository;

/**
 * 관리자 선택 분석의 요청·선점·만료와 문서 반려·삭제의 분석 개인정보 정리를 실제 PostgreSQL 스키마(ddl validate)에서 확인한다.
 * 사용자 경로가 만든 문서·원본 행은 JDBC로 만든다.
 */
@Testcontainers(disabledWithoutDocker = true)
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@org.springframework.test.context.ActiveProfiles("test")
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.NONE,
        classes = ContractOcrAnalysisPostgresTest.TestApplication.class,
        properties = {
            "spring.config.import=classpath:landy-runtime.yml,classpath:contract-ocr-test.yml",
            "spring.flyway.enabled=true",
            "spring.jpa.hibernate.ddl-auto=validate",
            "spring.jpa.open-in-view=false"
        })
class ContractOcrAnalysisPostgresTest {

    private static final Instant NOW = Instant.parse("2026-09-29T00:00:00Z");

    static final ContractOcrSharedPostgres.Database POSTGRES = ContractOcrSharedPostgres.newDatabase();

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
        registry.add("spring.datasource.driver-class-name", () -> "org.postgresql.Driver");
    }

    @Autowired
    ContractOcrAnalysisManager contractOcrAnalysisManager;

    @Autowired
    ContractOcrAnalysisRepository analyses;

    @Autowired
    ContractOcrAnalysisRetention contractOcrAnalysisRetention;

    @Autowired
    PlatformTransactionManager transactionManager;

    @Autowired
    JdbcTemplate jdbc;

    @MockitoBean
    ContractOcrAnalysisInvoker invoker;

    @BeforeEach
    void clean() {
        analyses.deleteAllInBatch();
        jdbc.update("delete from contract_sources");
        jdbc.update("delete from contract_documents");
        jdbc.update("delete from contract_analysis_owners");
        jdbc.update("delete from contract_analysis_documents");
    }

    @Test
    void 응답은_외부호출을_기다리지_않고_중복요청은_한_분석과_이벤트만_남긴다() throws Exception {
        UUID documentId = submittedDocument();
        CountDownLatch invoked = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        AtomicReference<Thread> invokeThread = new AtomicReference<>();
        doAnswer(call -> {
                    invokeThread.set(Thread.currentThread());
                    invoked.countDown();
                    assertThat(release.await(5, TimeUnit.SECONDS)).isTrue();
                    return null;
                })
                .when(invoker)
                .invoke(any());
        try {
            var first = contractOcrAnalysisManager.prepare(7L, documentId);
            assertThat(invoked.await(5, TimeUnit.SECONDS)).isTrue();
            var duplicate = contractOcrAnalysisManager.prepare(7L, documentId);
            assertThat(duplicate.analysisId()).isEqualTo(first.analysisId());
            assertThat(invokeThread.get()).isNotSameAs(Thread.currentThread());
            assertThat(analyses.count()).isOne();
            assertThat(jdbc.queryForObject(
                            "select ocr_analysis_requested from contract_documents where document_public_id = ?",
                            Boolean.class,
                            documentId))
                    .isTrue();
            assertThat(jdbc.queryForObject(
                            "select has_optional_analysis from contract_analysis_owners where user_id = 10",
                            Boolean.class))
                    .isTrue();
            assertThat(jdbc.queryForObject(
                            "select user_id from contract_analysis_documents where document_public_id = ?",
                            Long.class,
                            documentId))
                    .isEqualTo(10L);
            ArgumentCaptor<ContractOcrAnalysisTask> task = ArgumentCaptor.forClass(ContractOcrAnalysisTask.class);
            verify(invoker, times(1)).invoke(task.capture());
            assertThat(task.getValue().attemptId()).isEqualTo(first.analysisId().toString());
            assertThat(task.getValue().sources()).singleElement().satisfies(source -> {
                assertThat(source.objectVersionId()).isEqualTo("pinned-version");
                assertThat(source.objectKey())
                        .startsWith("temporary/users/10/jobs/")
                        .endsWith("/original");
                assertThat(source.checksumSha256()).isEqualTo("dGVzdA==");
            });
            assertDocumentUnchanged(documentId);
        } finally {
            release.countDown();
        }
    }

    @Test
    void 요청_트랜잭션이_롤백되면_분석행과_Lambda실행이_모두_없다() {
        UUID documentId = submittedDocument();
        tx().executeWithoutResult(status -> {
            contractOcrAnalysisManager.prepare(7L, documentId);
            status.setRollbackOnly();
        });
        assertThat(analyses.count()).isZero();
        assertThat(jdbc.queryForObject("select count(*) from contract_analysis_owners", Integer.class))
                .isZero();
        assertThat(jdbc.queryForObject(
                        "select ocr_analysis_requested from contract_documents where document_public_id = ?",
                        Boolean.class,
                        documentId))
                .isFalse();
        verifyNoInteractions(invoker);
    }

    @Test
    void 동시_invocation은_문서잠금_대기후_최신_claim을_읽고_한번만_진행한다() throws Exception {
        UUID documentId = submittedDocument();
        UUID analysisId = contractOcrAnalysisManager.prepare(7L, documentId).analysisId();
        verify(invoker, timeout(5000)).invoke(any());
        CountDownLatch claimed = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        CountDownLatch secondStarted = new CountDownLatch(1);
        AtomicInteger secondPid = new AtomicInteger();
        try (var executor = Executors.newFixedThreadPool(2)) {
            var first = executor.submit(() -> tx().execute(status -> {
                var result = contractOcrAnalysisManager.claim(analysisId, "first");
                claimed.countDown();
                await(release);
                return result.decision();
            }));
            assertThat(claimed.await(5, TimeUnit.SECONDS)).isTrue();
            var second = executor.submit(() -> tx().execute(status -> {
                secondPid.set(jdbc.queryForObject("select pg_backend_pid()", Integer.class));
                secondStarted.countDown();
                return contractOcrAnalysisManager.claim(analysisId, "second").decision();
            }));
            try {
                assertThat(secondStarted.await(5, TimeUnit.SECONDS)).isTrue();
                waitForDatabaseLock(secondPid.get());
            } finally {
                release.countDown();
            }
            assertThat(first.get(5, TimeUnit.SECONDS)).isEqualTo(ContractOcrClaimDecision.PROCEED);
            assertThat(second.get(5, TimeUnit.SECONDS)).isEqualTo(ContractOcrClaimDecision.STOP);
        }
        assertThat(analyses.findByAnalysisPublicIdAndDeletedAtIsNull(analysisId)
                        .orElseThrow()
                        .getInvocationId())
                .isEqualTo("first");
        assertDocumentUnchanged(documentId);
    }

    @Test
    void 만료후_명시_재요청은_새실행을_만들고_옛_콜백과_claim은_차단한다() {
        UUID documentId = submittedDocument();
        UUID oldId = contractOcrAnalysisManager.prepare(7L, documentId).analysisId();
        verify(invoker, timeout(5000)).invoke(any());
        assertThat(contractOcrAnalysisManager.claim(oldId, "old").decision())
                .isEqualTo(ContractOcrClaimDecision.PROCEED);
        jdbc.update(
                "update contract_ocr_analyses set deadline_at = ? where analysis_public_id = ?",
                java.sql.Timestamp.from(NOW),
                oldId);
        assertThat(contractOcrAnalysisManager
                        .findLatest(documentId)
                        .orElseThrow()
                        .status())
                .isEqualTo(ContractOcrAnalysisState.TIMED_OUT);
        UUID newId = contractOcrAnalysisManager.prepare(7L, documentId).analysisId();
        verify(invoker, timeout(5000).times(2)).invoke(any());
        assertThat(newId).isNotEqualTo(oldId);
        assertThat(contractOcrAnalysisManager.claim(oldId, "old").decision()).isEqualTo(ContractOcrClaimDecision.STOP);
        assertThat(contractOcrAnalysisManager.callbackTask(oldId, "old")).isEmpty();
        assertThat(contractOcrAnalysisManager.claim(newId, "new").decision())
                .isEqualTo(ContractOcrClaimDecision.PROCEED);
        assertDocumentUnchanged(documentId);
    }

    @Test
    void 문서_반려_삭제와_같은_트랜잭션의_분석정리는_개인정보를_지우고_옛콜백도_중단한다() {
        UUID documentId = submittedDocument();
        UUID id = contractOcrAnalysisManager.prepare(7L, documentId).analysisId();
        verify(invoker, timeout(5000)).invoke(any());
        jdbc.update(
                "update contract_ocr_analyses set result_json = ? where analysis_public_id = ?",
                "{\"tenantName\":\"테스트 임차인\"}",
                id);
        tx().executeWithoutResult(status -> {
            deleteDocument(documentId);
            contractOcrAnalysisRetention.eraseForDocument(documentId);
        });
        assertThat(contractOcrAnalysisManager.ownsAttempt(id)).isTrue();
        assertThat(contractOcrAnalysisManager.claim(id, "late").decision()).isEqualTo(ContractOcrClaimDecision.STOP);
        assertThat(jdbc.queryForObject(
                        "select source_payload_json from contract_ocr_analyses where analysis_public_id = ?",
                        String.class,
                        id))
                .isEqualTo("{}");
        assertThat(analyses.findByAnalysisPublicIdAndDeletedAtIsNull(id)).isEmpty();
        assertThat(jdbc.queryForObject(
                        "select deleted_at from contract_ocr_analyses where analysis_public_id = ?",
                        LocalDateTime.class,
                        id))
                .isEqualTo(LocalDateTime.ofInstant(NOW, ZoneOffset.UTC));
        assertThat(jdbc.queryForObject(
                        "select deleted_at from contract_documents where document_public_id = ?",
                        LocalDateTime.class,
                        documentId))
                .isNotNull();
        assertThat(jdbc.queryForObject(
                        "select result_json from contract_ocr_analyses where analysis_public_id = ?", String.class, id))
                .isNull();
    }

    @Test
    void 업무문서가_없는_분석도_정리하고_재삭제를_위한_표식을_남긴다() {
        UUID documentId = submittedDocument();
        List<String> tables = List.of(
                "contract_ocr_analyses",
                "contract_documents",
                "contract_analysis_documents",
                "contract_analysis_owners");
        // 앱의 표식 기록과 orphan 정리를 DB trigger가 대신하지 못하게 전체 시나리오에서 사용자 trigger를 끈다.
        try {
            tables.forEach(table -> jdbc.execute("ALTER TABLE " + table + " DISABLE TRIGGER USER"));
            UUID analysisId = contractOcrAnalysisManager.prepare(7L, documentId).analysisId();
            assertThat(jdbc.queryForObject(
                            "select user_id from contract_analysis_documents where document_public_id = ?",
                            Long.class,
                            documentId))
                    .isEqualTo(10L);
            assertThat(jdbc.queryForObject(
                            "select has_optional_analysis from contract_analysis_owners where user_id = 10",
                            Boolean.class))
                    .isTrue();
            assertThat(jdbc.queryForObject(
                            "select ocr_analysis_requested from contract_documents where document_public_id = ?",
                            Boolean.class,
                            documentId))
                    .isTrue();
            verify(invoker, timeout(5000)).invoke(any());
            jdbc.update(
                    "update contract_ocr_analyses set result_json = ? where analysis_public_id = ?",
                    "{\"tenantName\":\"테스트 임차인\"}",
                    analysisId);
            jdbc.update("delete from contract_documents where document_public_id = ?", documentId);

            tx().executeWithoutResult(status -> {
                contractOcrAnalysisRetention.eraseForDocument(documentId);
                status.setRollbackOnly();
            });
            assertThat(analyses.findByAnalysisPublicIdAndDeletedAtIsNull(analysisId))
                    .isPresent()
                    .get()
                    .extracting(ContractOcrAnalysis::getResultJson)
                    .isEqualTo("{\"tenantName\":\"테스트 임차인\"}");
            tx().executeWithoutResult(status -> contractOcrAnalysisRetention.eraseForDocument(documentId));

            assertThat(jdbc.queryForMap(
                            "select result_json, source_payload_json, deleted_at from contract_ocr_analyses"
                                    + " where analysis_public_id = ?",
                            analysisId))
                    .containsEntry("result_json", null)
                    .containsEntry("source_payload_json", "{}")
                    .containsEntry(
                            "deleted_at", java.sql.Timestamp.valueOf(LocalDateTime.ofInstant(NOW, ZoneOffset.UTC)));
            assertThat(jdbc.queryForObject(
                            "select count(*) from contract_analysis_documents where document_public_id = ?",
                            Long.class,
                            documentId))
                    .isOne();
        } finally {
            tables.forEach(table -> jdbc.execute("ALTER TABLE " + table + " ENABLE TRIGGER USER"));
        }
    }

    @Test
    void 문서삭제가_롤백되면_문서와_분석_결과를_모두_보존한다() {
        UUID documentId = submittedDocument();
        UUID id = contractOcrAnalysisManager.prepare(7L, documentId).analysisId();
        verify(invoker, timeout(5000)).invoke(any());
        String result = "{\"tenantName\":\"테스트 임차인\"}";
        jdbc.update("update contract_ocr_analyses set result_json = ? where analysis_public_id = ?", result, id);
        tx().executeWithoutResult(status -> {
            deleteDocument(documentId);
            contractOcrAnalysisRetention.eraseForDocument(documentId);
            status.setRollbackOnly();
        });
        assertThat(jdbc.queryForObject(
                        "select deleted_at from contract_documents where document_public_id = ?",
                        LocalDateTime.class,
                        documentId))
                .isNull();
        var analysis = analyses.findByAnalysisPublicIdAndDeletedAtIsNull(id).orElseThrow();
        assertThat(analysis.getResultJson()).isEqualTo(result);
        assertThat(analysis.getSourcePayloadJson()).isNotEqualTo("{}");
    }

    /** 사용자 경로가 제출을 마쳐 검수를 기다리는 문서와 고정 version의 원본 한 장이다. */
    private UUID submittedDocument() {
        UUID documentId = UUID.randomUUID();
        UUID jobId = UUID.randomUUID();
        UUID sourceId = UUID.randomUUID();
        LocalDateTime created = LocalDateTime.ofInstant(NOW.minusSeconds(600), ZoneOffset.UTC);
        jdbc.update("""
                insert into contract_documents
                    (document_public_id, job_public_id, user_id, property_id, document_index, analysis_status,
                     decision_status, draft_revision, warning_count, row_version, created_at, updated_at)
                values (?, ?, 10, 20, 0, 'REVIEW_REQUIRED', 'PENDING', 0, 0, 0, ?, ?)
                """, documentId, jobId, created, created);
        jdbc.update(
                """
                insert into contract_sources
                    (source_public_id, document_public_id, job_public_id, user_id, source_index, status, object_key,
                     object_version_id, checksum_sha256, content_type, content_length, created_at, updated_at)
                values (?, ?, ?, 10, 0, 'COMMITTED', ?, 'pinned-version', 'dGVzdA==', 'image/jpeg', 100, ?, ?)
                """,
                sourceId,
                documentId,
                jobId,
                "temporary/users/10/jobs/" + jobId + "/documents/" + documentId + "/sources/" + sourceId + "/original",
                created,
                created);
        return documentId;
    }

    /** 사용자 경로의 문서 삭제와 같은 감사 컬럼 갱신이다. */
    private void deleteDocument(UUID documentId) {
        LocalDateTime deletedAt = LocalDateTime.ofInstant(NOW, ZoneOffset.UTC);
        jdbc.update(
                "update contract_documents set deleted_at = ?, updated_at = ?, row_version = row_version + 1"
                        + " where document_public_id = ?",
                deletedAt,
                deletedAt,
                documentId);
    }

    private void assertDocumentUnchanged(UUID documentId) {
        assertThat(jdbc.queryForMap(
                        "select analysis_status, decision_status, current_attempt_public_id, tenant_id"
                                + " from contract_documents where document_public_id = ?",
                        documentId))
                .containsEntry("analysis_status", "REVIEW_REQUIRED")
                .containsEntry("decision_status", "PENDING")
                .containsEntry("current_attempt_public_id", null)
                .containsEntry("tenant_id", null);
    }

    private TransactionTemplate tx() {
        return new TransactionTemplate(transactionManager);
    }

    private static void await(CountDownLatch latch) {
        try {
            assertThat(latch.await(10, TimeUnit.SECONDS)).isTrue();
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            throw new AssertionError(exception);
        }
    }

    private void waitForDatabaseLock(int pid) throws InterruptedException {
        long until = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while (System.nanoTime() < until) {
            if (Boolean.TRUE.equals(jdbc.queryForObject(
                    "select exists(select 1 from pg_stat_activity where pid = ? and wait_event_type = 'Lock')",
                    Boolean.class,
                    pid))) {
                return;
            }
            Thread.sleep(10);
        }
        throw new AssertionError("두 번째 invocation이 문서 row lock을 기다리지 않았습니다.");
    }

    @SpringBootConfiguration
    @EnableAutoConfiguration
    @EnableAsync
    @EntityScan(basePackageClasses = ContractOcrAnalysis.class)
    @EnableJpaRepositories(basePackageClasses = ContractOcrAnalysisRepository.class)
    @Import({
        ContractOcrAnalysisManager.class,
        ContractOcrAnalysisRequestedListener.class,
        ContractOcrAnalysisRetention.class,
        ContractOcrAnalysisRetentionRepository.class
    })
    static class TestApplication {

        /** contract-ocr 작업과 contract-ocr 엔티티 감사가 같은 고정 시각을 쓴다. */
        @Bean(name = ContractOcrClockConfig.CONTRACT_OCR_CLOCK, defaultCandidate = false)
        Clock contractOcrClock() {
            return Clock.fixed(NOW, ZoneOffset.UTC);
        }

        @Bean
        ContractOcrAnalysisProperties analysisProperties() {
            return new ContractOcrAnalysisProperties(true, Duration.ofMinutes(5));
        }
    }
}
