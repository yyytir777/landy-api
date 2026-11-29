package com.landy.core.rental.contract.infra.persistence;

import static org.assertj.core.api.Assertions.assertThat;

import java.sql.Connection;
import java.sql.DriverManager;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import org.flywaydb.core.api.callback.Callback;
import org.flywaydb.core.api.callback.Context;
import org.flywaydb.core.api.callback.Event;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.junit.jupiter.Testcontainers;

import com.landy.core.fixture.PostgresFlywayTestFixture;
import com.landy.core.fixture.SharedPostgres;

/** V76 적용 후의 고아·삭제된 분석 백필과 구 writer INSERT의 문서별 정리 표식을 검증한다. */
@Testcontainers(disabledWithoutDocker = true)
class ContractAnalysisDocumentMigrationPostgresTest {

    private static final OffsetDateTime NOW = OffsetDateTime.of(2026, 10, 3, 0, 0, 0, 0, ZoneOffset.UTC);
    private static final UUID EXISTING_DOCUMENT = UUID.randomUUID();
    private static final UUID ORPHAN_DOCUMENT = UUID.randomUUID();
    private static final UUID DELETED_DOCUMENT = UUID.randomUUID();
    private static final UUID ROLLING_WRITER_DOCUMENT = UUID.randomUUID();
    private static JdbcTemplate jdbc;
    private static TransactionTemplate transaction;

    private static final SharedPostgres.Database POSTGRES = SharedPostgres.newDatabase();

    @BeforeAll
    static void migrateExistingAnalyses() throws Exception {
        migrate("76");
        DriverManagerDataSource dataSource =
                new DriverManagerDataSource(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
        jdbc = new JdbcTemplate(dataSource);
        transaction = new TransactionTemplate(new DataSourceTransactionManager(dataSource));
        insertDocument(EXISTING_DOCUMENT, 71L);
        insertAnalysis(EXISTING_DOCUMENT, 71L, false);
        insertAnalysis(EXISTING_DOCUMENT, 71L, false);
        insertAnalysis(ORPHAN_DOCUMENT, 71L, false);
        insertDocument(DELETED_DOCUMENT, 72L);
        insertAnalysis(DELETED_DOCUMENT, 72L, true);
        jdbc.update(
                "UPDATE contract_documents SET deleted_at = ? WHERE document_public_id = ?",
                NOW.toLocalDateTime(),
                DELETED_DOCUMENT);
        migrateWithConcurrentOldWriter();
    }

    @Test
    void oldAnalysisInsertMarksMissingDocumentsAndCoexistsWithExplicitApplicationMarker() {
        UUID orphan = UUID.randomUUID();
        insertAnalysis(orphan, 73L, false);
        assertMarker(orphan, 73L);

        UUID document = UUID.randomUUID();
        insertDocument(document, 74L);
        jdbc.update(
                "INSERT INTO contract_analysis_documents (document_public_id, user_id) VALUES (?, ?)", document, 74L);
        insertAnalysis(document, 74L, false);
        insertAnalysis(document, 74L, false);

        assertMarker(document, 74L);
        assertThat(jdbc.queryForMap(
                        "SELECT ocr_analysis_requested, row_version, updated_at FROM contract_documents"
                                + " WHERE document_public_id = ?",
                        document))
                .containsEntry("ocr_analysis_requested", true)
                .containsEntry("row_version", 0L)
                .containsEntry("updated_at", java.sql.Timestamp.valueOf(NOW.toLocalDateTime()));
        assertThat(jdbc.queryForObject(
                        "SELECT has_optional_analysis FROM contract_analysis_owners WHERE user_id = 74", Boolean.class))
                .isTrue();
    }

    @Test
    void orphanRetentionErasesPayloadAndKeepsMarkerUntilUserWithdrawal() {
        UUID orphan = UUID.randomUUID();
        insertAnalysis(orphan, 75L, false);
        ContractAnalysisRetentionRepository retention = new ContractAnalysisRetentionRepository(jdbc);
        LocalDateTime deletedAt = NOW.toLocalDateTime().plusDays(1);

        transaction.executeWithoutResult(status -> retention.eraseForDocument(orphan, deletedAt));
        transaction.executeWithoutResult(status -> retention.eraseForDocument(orphan, deletedAt.plusDays(1)));

        assertThat(jdbc.queryForMap(
                        "SELECT result_json, source_payload_json, deleted_at FROM contract_ocr_analyses"
                                + " WHERE document_public_id = ?",
                        orphan))
                .containsEntry("result_json", null)
                .containsEntry("source_payload_json", "{}")
                .containsEntry("deleted_at", java.sql.Timestamp.valueOf(deletedAt));
        assertMarker(orphan, 75L);

        transaction.executeWithoutResult(status -> retention.eraseForUser(75L, deletedAt.plusDays(2)));
        assertThat(jdbc.queryForObject(
                        "SELECT COUNT(*) FROM contract_analysis_documents WHERE document_public_id = ?",
                        Long.class,
                        orphan))
                .isZero();
    }

    private static void insertDocument(UUID documentId, Long userId) {
        jdbc.update("""
                INSERT INTO contract_documents
                    (document_public_id, job_public_id, user_id, property_id, document_index,
                     analysis_status, decision_status, created_at, updated_at)
                VALUES (?, ?, ?, 1, 0, 'REVIEW_REQUIRED', 'PENDING', ?, ?)
                """, documentId, UUID.randomUUID(), userId, NOW.toLocalDateTime(), NOW.toLocalDateTime());
    }

    private static void insertAnalysis(UUID documentId, Long userId, boolean deleted) {
        insertAnalysis(jdbc, documentId, userId, deleted);
    }

    private static void insertAnalysis(JdbcTemplate destination, UUID documentId, Long userId, boolean deleted) {
        destination.update(
                """
                INSERT INTO contract_ocr_analyses
                    (analysis_public_id, document_public_id, user_id, requested_by, status, requested_at,
                     deadline_at, source_payload_json, result_json, created_at, updated_at, deleted_at)
                VALUES (?, ?, ?, 1, 'SUCCEEDED', ?, ?, '{"phone":"01012345678"}', '{"name":"임차인"}', ?, ?, ?)
                """,
                UUID.randomUUID(),
                documentId,
                userId,
                NOW,
                NOW.plusMinutes(5),
                NOW.toLocalDateTime(),
                NOW.toLocalDateTime(),
                deleted ? NOW.toLocalDateTime() : null);
    }

    private static void assertMarker(UUID documentId, Long userId) {
        assertThat(jdbc.queryForObject(
                        "SELECT user_id FROM contract_analysis_documents WHERE document_public_id = ?",
                        Long.class,
                        documentId))
                .isEqualTo(userId);
    }

    private static void migrate(String target) {
        migrate(target, new Callback[0]);
    }

    private static void migrate(String target, Callback... callbacks) {
        PostgresFlywayTestFixture.configure()
                .dataSource(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword())
                .locations("classpath:db/migration")
                .target(target)
                .callbacks(callbacks)
                .load()
                .migrate();
    }

    private static void migrateWithConcurrentOldWriter() throws Exception {
        CountDownLatch migrationStatementsFinished = new CountDownLatch(1);
        CountDownLatch releaseMigrationCommit = new CountDownLatch(1);
        CountDownLatch oldWriterStarted = new CountDownLatch(1);
        AtomicInteger oldWriterPid = new AtomicInteger();
        Callback beforeMigrationCommit = new Callback() {

            @Override
            public boolean supports(Event event, Context context) {
                return event == Event.AFTER_EACH_MIGRATE
                        && "77".equals(context.getMigrationInfo().getVersion().getVersion());
            }

            @Override
            public boolean canHandleInTransaction(Event event, Context context) {
                return true;
            }

            @Override
            public void handle(Event event, Context context) {
                migrationStatementsFinished.countDown();
                try {
                    assertThat(releaseMigrationCommit.await(10, TimeUnit.SECONDS))
                            .isTrue();
                } catch (InterruptedException exception) {
                    Thread.currentThread().interrupt();
                    throw new AssertionError(exception);
                }
            }

            @Override
            public String getCallbackName() {
                return "verify-concurrent-analysis-writer";
            }
        };
        try (ExecutorService executor = Executors.newFixedThreadPool(2)) {
            Future<?> migration = executor.submit(() -> migrate("77", beforeMigrationCommit));
            try {
                assertThat(migrationStatementsFinished.await(10, TimeUnit.SECONDS))
                        .isTrue();
                Future<?> oldWriter = executor.submit(() -> {
                    try (Connection connection = DriverManager.getConnection(
                            POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword())) {
                        JdbcTemplate writer = new JdbcTemplate(new SingleConnectionDataSource(connection, true));
                        oldWriterPid.set(writer.queryForObject("SELECT pg_backend_pid()", Integer.class));
                        oldWriterStarted.countDown();
                        insertAnalysis(writer, ROLLING_WRITER_DOCUMENT, 79L, false);
                    } catch (Exception exception) {
                        throw new IllegalStateException(exception);
                    }
                });
                assertThat(oldWriterStarted.await(5, TimeUnit.SECONDS)).isTrue();
                long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
                while (System.nanoTime() < deadline
                        && !Boolean.TRUE.equals(jdbc.queryForObject(
                                "SELECT EXISTS (SELECT 1 FROM pg_stat_activity WHERE pid = ? AND wait_event_type = 'Lock')",
                                Boolean.class,
                                oldWriterPid.get()))) {
                    Thread.sleep(20);
                }
                assertThat(jdbc.queryForObject(
                                "SELECT wait_event_type FROM pg_stat_activity WHERE pid = ?",
                                String.class,
                                oldWriterPid.get()))
                        .isEqualTo("Lock");
                assertThat(oldWriter.isDone()).isFalse();
                releaseMigrationCommit.countDown();
                migration.get(10, TimeUnit.SECONDS);
                oldWriter.get(10, TimeUnit.SECONDS);
            } finally {
                releaseMigrationCommit.countDown();
            }
        }
    }
}
