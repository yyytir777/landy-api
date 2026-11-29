package com.landy.core.rental.contract.infra.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;

import org.flywaydb.core.api.configuration.FluentConfiguration;
import org.hibernate.Session;
import org.hibernate.SessionFactory;
import org.hibernate.Transaction;
import org.hibernate.cfg.Configuration;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.junit.jupiter.Testcontainers;

import com.landy.core.fixture.PostgresFlywayTestFixture;
import com.landy.core.fixture.SharedPostgres;

@Testcontainers(disabledWithoutDocker = true)
class ContractTableSeparationPostgresMigrationTest {

    private static final SharedPostgres.Database POSTGRES = SharedPostgres.newDatabase();

    private static final List<TableMapping> TABLES = List.of(
            new TableMapping("contract_ocr_jobs", "contract_uploads", "contract_ocr_job_id"),
            new TableMapping("contract_ocr_documents", "contract_documents", "contract_ocr_document_id"),
            new TableMapping("contract_ocr_sources", "contract_sources", "contract_ocr_source_id"),
            new TableMapping("contract_ocr_capacity_gate", "contract_capacity_gate", "capacity_gate_id"),
            new TableMapping(
                    "contract_ocr_idempotency_receipts",
                    "contract_idempotency_receipts",
                    "contract_ocr_idempotency_receipt_id"),
            new TableMapping(
                    "contract_ocr_storage_outbox", "contract_storage_outbox", "contract_ocr_storage_outbox_id"),
            new TableMapping(
                    "contract_ocr_stored_documents", "contract_stored_documents", "contract_ocr_stored_document_id"),
            new TableMapping(
                    "contract_ocr_tenant_registration_receipts",
                    "contract_tenant_registration_receipts",
                    "contract_ocr_tenant_registration_receipt_id"));

    private static final List<PreservedRow> ORIGINAL_ROWS = new ArrayList<>();
    private static final List<PreservedTable> ORIGINAL_TABLES = new ArrayList<>();
    private static final UUID ANALYZED_DOCUMENT = UUID.randomUUID();
    private static final UUID DELETED_ANALYSIS_DOCUMENT = UUID.randomUUID();
    private static final UUID PLAIN_DOCUMENT = UUID.randomUUID();
    private static JdbcTemplate jdbc;

    @BeforeAll
    static void migrateExistingWorkflow() {
        migrate("75");
        jdbc = new JdbcTemplate(
                new DriverManagerDataSource(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword()));
        seedExistingWorkflow();
        for (TableMapping mapping : TABLES) {
            Map<String, Object> row = jdbc.queryForMap(
                    "SELECT * FROM " + mapping.oldName() + " ORDER BY " + mapping.idColumn() + " LIMIT 1");
            ORIGINAL_ROWS.add(new PreservedRow(mapping.newName(), mapping.idColumn(), row));
            String sequence = jdbc.queryForObject(
                    "SELECT pg_get_serial_sequence(?, ?)", String.class, mapping.oldName(), mapping.idColumn());
            List<Long> indexOids = jdbc.queryForList(
                    "SELECT indexrelid::bigint FROM pg_index WHERE indrelid = ?::regclass ORDER BY indexrelid",
                    Long.class,
                    mapping.oldName());
            List<String> constraintNames = jdbc.queryForList(
                    "SELECT conname FROM pg_constraint WHERE conrelid = ?::regclass ORDER BY conname",
                    String.class,
                    mapping.oldName());
            ORIGINAL_TABLES.add(
                    new PreservedTable(mapping, relationOid(mapping.oldName()), sequence, indexOids, constraintNames));
        }
        captureOcrRows("contract_ocr_analyses", "contract_ocr_analysis_id");
        captureOcrRows("contract_ocr_attempts", "contract_ocr_attempt_id");
        captureOcrRows("contract_ocr_outbox", "contract_ocr_outbox_event_id");
        captureOcrRows("contract_ocr_action_outbox", "contract_ocr_action_outbox_id");
        migrate("76");
    }

    @Test
    void oldAndNewWritersReadAndUpdateTheSameRowsWithDefaultIdentityValues() {
        UUID oldUploadId = UUID.randomUUID();
        Long oldId = insertUpload("contract_ocr_jobs", oldUploadId, 200L);
        assertThat(jdbc.queryForObject(
                        "SELECT contract_ocr_job_id FROM contract_uploads WHERE job_public_id = ?",
                        Long.class,
                        oldUploadId))
                .isEqualTo(oldId);
        jdbc.update("""
                UPDATE contract_uploads SET status = 'COMPLETED', row_version = row_version + 1
                WHERE job_public_id = ?
                """, oldUploadId);
        assertThat(jdbc.queryForMap(
                        "SELECT status, row_version FROM contract_ocr_jobs WHERE job_public_id = ?", oldUploadId))
                .containsEntry("status", "COMPLETED")
                .containsEntry("row_version", 1L);

        UUID newUploadId = UUID.randomUUID();
        Long newId = insertUpload("contract_uploads", newUploadId, 201L);
        assertThat(newId).isGreaterThan(oldId);
        assertThat(jdbc.queryForObject(
                        "SELECT contract_ocr_job_id FROM contract_ocr_jobs WHERE job_public_id = ?",
                        Long.class,
                        newUploadId))
                .isEqualTo(newId);

        UUID plainDocumentId = UUID.randomUUID();
        insertDocument("contract_ocr_documents", plainDocumentId, 202L);
        assertThat(analysisRequested(plainDocumentId)).isFalse();
        assertThat(ownerCount(202L)).isZero();
    }

    @Test
    void legacyHibernateMappingStillValidatesAndReceivesGeneratedIdentityThroughTheView() {
        try (SessionFactory sessionFactory = new Configuration()
                        .addAnnotatedClass(LegacyUpload.class)
                        .setProperty("hibernate.connection.url", POSTGRES.getJdbcUrl())
                        .setProperty("hibernate.connection.username", POSTGRES.getUsername())
                        .setProperty("hibernate.connection.password", POSTGRES.getPassword())
                        .setProperty("hibernate.hbm2ddl.auto", "validate")
                        .buildSessionFactory();
                Session session = sessionFactory.openSession()) {
            LegacyUpload upload = new LegacyUpload();
            upload.jobPublicId = UUID.randomUUID();
            upload.userId = 210L;
            upload.propertyId = 1L;
            upload.status = "UPLOADING";
            upload.expiresAt = LocalDateTime.now().plusDays(1);
            upload.createdAt = LocalDateTime.now();
            upload.updatedAt = upload.createdAt;
            Transaction transaction = session.beginTransaction();
            session.persist(upload);
            transaction.commit();
            assertThat(upload.id).isPositive();
            assertThat(jdbc.queryForObject(
                            "SELECT contract_ocr_job_id FROM contract_uploads WHERE job_public_id = ?",
                            Long.class,
                            upload.jobPublicId))
                    .isEqualTo(upload.id);
        }
    }

    @Test
    void oldViewAndPhysicalTableShareRowLocksAndVersionUpdates() throws SQLException {
        UUID uploadId = UUID.randomUUID();
        insertUpload("contract_uploads", uploadId, 220L);
        try (Connection oldConnection = connection();
                Connection newConnection = connection()) {
            oldConnection.setAutoCommit(false);
            try (PreparedStatement lock = oldConnection.prepareStatement(
                    "SELECT * FROM contract_ocr_jobs WHERE job_public_id = ? FOR UPDATE")) {
                lock.setObject(1, uploadId);
                try (ResultSet locked = lock.executeQuery()) {
                    assertThat(locked.next()).isTrue();
                }
            }
            try (PreparedStatement skip = newConnection.prepareStatement(
                    "SELECT * FROM contract_uploads WHERE job_public_id = ? FOR UPDATE SKIP LOCKED")) {
                skip.setObject(1, uploadId);
                try (ResultSet skipped = skip.executeQuery()) {
                    assertThat(skipped.next()).isFalse();
                }
            }
            try (PreparedStatement conflict = newConnection.prepareStatement(
                    "SELECT * FROM contract_uploads WHERE job_public_id = ? FOR UPDATE NOWAIT")) {
                conflict.setObject(1, uploadId);
                assertThatThrownBy(conflict::executeQuery)
                        .isInstanceOfSatisfying(
                                SQLException.class,
                                exception -> assertThat(exception.getSQLState()).isEqualTo("55P03"));
            }
            try (PreparedStatement update = oldConnection.prepareStatement("""
                    UPDATE contract_ocr_jobs SET row_version = row_version + 1
                    WHERE job_public_id = ? AND row_version = 0
                    """)) {
                update.setObject(1, uploadId);
                assertThat(update.executeUpdate()).isEqualTo(1);
            }
            oldConnection.commit();
        }
        assertThat(jdbc.queryForObject(
                        "SELECT row_version FROM contract_uploads WHERE job_public_id = ?", Long.class, uploadId))
                .isEqualTo(1L);
    }

    @Test
    void rollingOldAnalysisAndLegacyWritersRecordPresenceAndPreserveBothOwnerFlags() {
        UUID documentId = UUID.randomUUID();
        insertDocument("contract_ocr_documents", documentId, 230L);
        Map<String, Object> previousAudit = jdbc.queryForMap(
                "SELECT row_version, created_at, updated_at FROM contract_documents WHERE document_public_id = ?",
                documentId);
        assertThat(analysisRequested(documentId)).isFalse();
        assertThat(ownerCount(230L)).isZero();

        insertAnalysis(documentId, 230L, false);
        insertAnalysis(documentId, 230L, true);
        assertThat(analysisRequested(documentId)).isTrue();
        assertOwner(230L, true, false);
        assertThat(ownerCount(230L)).isEqualTo(1L);
        assertThat(jdbc.queryForMap(
                        "SELECT row_version, created_at, updated_at FROM contract_documents WHERE document_public_id = ?",
                        documentId))
                .isEqualTo(previousAudit);

        insertAttempt(documentId, 230L, false);
        assertOwner(230L, true, true);
        UUID legacyOnlyDocumentId = UUID.randomUUID();
        insertDocument("contract_documents", legacyOnlyDocumentId, 231L);
        insertLegacyAction(legacyOnlyDocumentId, false);
        assertOwner(231L, false, true);
        insertAnalysis(legacyOnlyDocumentId, 231L, false);
        assertOwner(231L, true, true);

        UUID dispatchDocumentId = UUID.randomUUID();
        insertDocument("contract_documents", dispatchDocumentId, 232L);
        insertLegacyDispatch(dispatchDocumentId, false);
        assertOwner(232L, false, true);
        insertAnalysis(UUID.randomUUID(), 233L, true);
        assertOwner(233L, true, false);
        insertAttempt(UUID.randomUUID(), 234L, true);
        assertOwner(234L, false, true);

        jdbc.update("DELETE FROM contract_ocr_analyses WHERE user_id = 230");
        assertThat(analysisRequested(documentId)).isTrue();
        assertOwner(230L, true, true);
    }

    private static void seedExistingWorkflow() {
        UUID uploadId = UUID.randomUUID();
        insertUpload("contract_ocr_jobs", uploadId, 100L);
        insertDocument("contract_ocr_documents", ANALYZED_DOCUMENT, 100L);
        insertDocument("contract_ocr_documents", DELETED_ANALYSIS_DOCUMENT, 101L);
        insertDocument("contract_ocr_documents", PLAIN_DOCUMENT, 102L);
        jdbc.update("""
                INSERT INTO contract_ocr_sources
                    (source_public_id, document_public_id, job_public_id, user_id, source_index, status,
                     object_key, checksum_sha256, content_type, content_length, created_at, updated_at)
                VALUES (?, ?, ?, 100, 0, 'COMMITTED', 'contracts/original.jpg', 'checksum', 'image/jpeg', 10, now(), now())
                """, UUID.randomUUID(), ANALYZED_DOCUMENT, uploadId);
        jdbc.update("""
                INSERT INTO contract_ocr_idempotency_receipts
                    (scope, user_id, resource_public_id, idempotency_key_hash, payload_hash, expires_at, created_at, updated_at)
                VALUES ('JOB_CREATE', 100, ?, 'legacy-key', 'legacy-payload', now() + interval '1 day', now(), now())
                """, uploadId);
        jdbc.update("""
                INSERT INTO contract_ocr_stored_documents
                    (document_public_id, user_id, property_id, s3_prefix, status, created_at, updated_at)
                VALUES (?, 100, 1, 'contracts/stored', 'STORING', now(), now())
                """, ANALYZED_DOCUMENT);
        jdbc.update("""
                INSERT INTO contract_ocr_storage_outbox
                    (operation_key, operation_type, status, document_public_id, payload_json, available_at, created_at, updated_at)
                VALUES ('legacy-storage-key', 'PURGE_PREFIX', 'PENDING', ?, '{"prefix":"contracts/stored"}', now(), now(), now())
                """, ANALYZED_DOCUMENT);
        jdbc.update("""
                INSERT INTO contract_ocr_tenant_registration_receipts
                    (document_public_id, user_id, idempotency_key_hash, payload_hash, tenant_id, created_at, updated_at)
                VALUES (?, 100, 'registration-key', 'registration-payload', 1, now(), now())
                """, ANALYZED_DOCUMENT);
        insertAnalysis(ANALYZED_DOCUMENT, 100L, false);
        insertAnalysis(DELETED_ANALYSIS_DOCUMENT, 101L, true);
        jdbc.update(
                "UPDATE contract_ocr_documents SET deleted_at = now() WHERE document_public_id = ?",
                DELETED_ANALYSIS_DOCUMENT);
        insertAnalysis(UUID.randomUUID(), 103L, true);
        insertAttempt(ANALYZED_DOCUMENT, 100L, false);
        insertAttempt(UUID.randomUUID(), 104L, true);
        UUID actionDocumentId = UUID.randomUUID();
        insertDocument("contract_ocr_documents", actionDocumentId, 105L);
        insertLegacyAction(actionDocumentId, true);
        UUID dispatchDocumentId = UUID.randomUUID();
        insertDocument("contract_ocr_documents", dispatchDocumentId, 106L);
        insertLegacyDispatch(dispatchDocumentId, true);
    }

    private static Long insertUpload(String table, UUID uploadId, Long userId) {
        return jdbc.queryForObject("INSERT INTO " + table + """
                 (job_public_id, user_id, property_id, status, expires_at, created_at, updated_at)
                VALUES (?, ?, 1, 'UPLOADING', now() + interval '1 day', now(), now()) RETURNING contract_ocr_job_id
                """, Long.class, uploadId, userId);
    }

    private static void insertDocument(String table, UUID documentId, Long userId) {
        jdbc.update("INSERT INTO " + table + """
                 (document_public_id, job_public_id, user_id, property_id, document_index,
                  analysis_status, decision_status, created_at, updated_at)
                VALUES (?, ?, ?, 1, 0, 'REVIEW_REQUIRED', 'PENDING', now(), now())
                """, documentId, UUID.randomUUID(), userId);
    }

    private static void insertAnalysis(UUID documentId, Long userId, boolean deleted) {
        jdbc.update("""
                INSERT INTO contract_ocr_analyses
                    (analysis_public_id, document_public_id, user_id, requested_by, status, requested_at, deadline_at,
                     source_payload_json, result_json, created_at, updated_at, deleted_at)
                VALUES (?, ?, ?, 1, 'SUCCEEDED', now(), now() + interval '1 hour', '{"source":"original"}',
                        '{"result":"draft"}', now(), now(), CASE WHEN ? THEN now() END)
                """, UUID.randomUUID(), documentId, userId, deleted);
    }

    private static void insertAttempt(UUID documentId, Long userId, boolean deleted) {
        jdbc.update("""
                INSERT INTO contract_ocr_attempts
                    (attempt_public_id, document_public_id, job_public_id, user_id, stage, status, created_at, updated_at, deleted_at)
                VALUES (?, ?, ?, ?, 'ANALYSIS', 'SUCCEEDED', now(), now(), CASE WHEN ? THEN now() END)
                """, UUID.randomUUID(), documentId, UUID.randomUUID(), userId, deleted);
    }

    private static void insertLegacyAction(UUID documentId, boolean deleted) {
        jdbc.update("""
                INSERT INTO contract_ocr_action_outbox
                    (operation_key, operation_type, status, job_public_id, document_public_id, attempt_public_id,
                     payload_json, available_at, created_at, updated_at, deleted_at)
                VALUES (?, 'AUTO_REGISTER', 'SUCCEEDED', ?, ?, ?, '{}', now(), now(), now(), CASE WHEN ? THEN now() END)
                """, UUID.randomUUID().toString(), UUID.randomUUID(), documentId, UUID.randomUUID(), deleted);
    }

    private static void insertLegacyDispatch(UUID documentId, boolean deleted) {
        jdbc.update("""
                INSERT INTO contract_ocr_outbox
                    (event_type, status, job_public_id, document_public_id, attempt_public_id, payload_json,
                     available_at, created_at, updated_at, deleted_at)
                VALUES ('ANALYZE_CONTRACT', 'SENT', ?, ?, ?, '{}', now(), now(), now(), CASE WHEN ? THEN now() END)
                """, UUID.randomUUID(), documentId, UUID.randomUUID(), deleted);
    }

    private static void captureOcrRows(String table, String idColumn) {
        for (Map<String, Object> row : jdbc.queryForList("SELECT * FROM " + table + " ORDER BY " + idColumn)) {
            ORIGINAL_ROWS.add(new PreservedRow(table, idColumn, row));
        }
    }

    private static Long relationOid(String table) {
        return jdbc.queryForObject("SELECT ?::regclass::oid::bigint", Long.class, table);
    }

    private static boolean analysisRequested(UUID documentId) {
        return Boolean.TRUE.equals(jdbc.queryForObject(
                "SELECT ocr_analysis_requested FROM contract_documents WHERE document_public_id = ?",
                Boolean.class,
                documentId));
    }

    private static Long ownerCount(Long userId) {
        return jdbc.queryForObject(
                "SELECT count(*) FROM contract_analysis_owners WHERE user_id = ?", Long.class, userId);
    }

    private static void assertOwner(Long userId, boolean optionalAnalysis, boolean legacyWorkflow) {
        assertThat(jdbc.queryForMap(
                        "SELECT has_optional_analysis, has_legacy_workflow FROM contract_analysis_owners WHERE user_id = ?",
                        userId))
                .containsEntry("has_optional_analysis", optionalAnalysis)
                .containsEntry("has_legacy_workflow", legacyWorkflow);
    }

    private static Connection connection() throws SQLException {
        return DriverManager.getConnection(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
    }

    private static void migrate(String target) {
        FluentConfiguration configuration = PostgresFlywayTestFixture.configure()
                .dataSource(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword())
                .locations("classpath:db/migration")
                .target(target);
        configuration.load().migrate();
    }

    private record TableMapping(String oldName, String newName, String idColumn) {}

    private record PreservedRow(String table, String idColumn, Map<String, Object> values) {}

    private record PreservedTable(
            TableMapping mapping, Long oid, String sequence, List<Long> indexOids, List<String> constraintNames) {}

    @Entity(name = "LegacyContractUploadSchemaStandIn")
    @Table(name = "contract_ocr_jobs")
    static class LegacyUpload {

        @Id
        @GeneratedValue(strategy = GenerationType.IDENTITY)
        @Column(name = "contract_ocr_job_id")
        private Long id;

        @Column(name = "job_public_id")
        private UUID jobPublicId;

        @Column(name = "user_id")
        private Long userId;

        @Column(name = "property_id")
        private Long propertyId;

        private String status;

        @Column(name = "expires_at")
        private LocalDateTime expiresAt;

        @Column(name = "created_at")
        private LocalDateTime createdAt;

        @Column(name = "updated_at")
        private LocalDateTime updatedAt;

        @Version
        @Column(name = "row_version")
        private Long rowVersion;

        protected LegacyUpload() {}
    }
}
