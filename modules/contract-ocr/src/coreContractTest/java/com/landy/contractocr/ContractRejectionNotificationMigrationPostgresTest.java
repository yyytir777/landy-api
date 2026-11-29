package com.landy.contractocr;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.junit.jupiter.Testcontainers;

import com.landy.core.fixture.PostgresFlywayTestFixture;
import com.landy.core.fixture.SharedPostgres;

/** 관리자 반려 정책 컬럼을 추가해도 기존 사용자 경로 insert와 저장된 결과의 알림 정책이 유지되는지 확인한다. */
@Testcontainers(disabledWithoutDocker = true)
class ContractRejectionNotificationMigrationPostgresTest {

    private static final SharedPostgres.Database POSTGRES = SharedPostgres.newDatabase();

    @Test
    @DisplayName("직접 문구 컬럼은 기존·구 writer 문서를 기본 문구로 유지하고 255자 본문을 보관한다")
    void customMessageMigrationPreservesOldWritersAndTheStorageBoundary() {
        String schema = "custom_rejection_message";
        migrateMessageSchema(schema, "85");
        String jdbcUrl =
                POSTGRES.getJdbcUrl() + (POSTGRES.getJdbcUrl().contains("?") ? "&" : "?") + "currentSchema=" + schema;
        JdbcTemplate jdbc =
                new JdbcTemplate(new DriverManagerDataSource(jdbcUrl, POSTGRES.getUsername(), POSTGRES.getPassword()));
        UUID oldDocument = insertDocument(jdbc, "DISCARDED");

        migrateMessageSchema(schema, "86");

        assertThat(jdbc.queryForObject(
                        "select rejection_notification_message from contract_documents where document_public_id = ?",
                        String.class,
                        oldDocument))
                .isNull();
        UUID oldWriterDocument = insertDocument(jdbc, "PENDING");
        String maximumMessage = "가".repeat(255);
        jdbc.update(
                "update contract_documents set rejection_notification_message = ? where document_public_id = ?",
                maximumMessage,
                oldWriterDocument);
        assertThat(jdbc.queryForObject(
                        "select rejection_notification_message from contract_documents where document_public_id = ?",
                        String.class,
                        oldWriterDocument))
                .isEqualTo(maximumMessage);
        assertThatThrownBy(() -> jdbc.update(
                        "update contract_documents set rejection_notification_message = ? where document_public_id = ?",
                        "가".repeat(256),
                        oldWriterDocument))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    private static void migrateMessageSchema(String schema, String target) {
        PostgresFlywayTestFixture.configure()
                .dataSource(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword())
                .schemas(schema)
                .defaultSchema(schema)
                .locations("classpath:db/migration")
                .target(target)
                .load()
                .migrate();
    }

    @Test
    @DisplayName("기존 문서는 알림 유지로 보충하고 컬럼 없는 신규 insert도 false이며 null은 거부한다")
    void preservesExistingNotificationPoliciesAndOldInserts() {
        migrate("73");
        JdbcTemplate jdbc = new JdbcTemplate(
                new DriverManagerDataSource(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword()));
        List<UUID> oldDocuments = List.of(
                insertDocument(jdbc, "PENDING"), insertDocument(jdbc, "REGISTERED"), insertDocument(jdbc, "DISCARDED"));

        migrate("74");

        for (UUID documentId : oldDocuments) {
            assertThat(suppressed(jdbc, documentId)).isFalse();
        }
        UUID insertedByOldWriter = insertDocument(jdbc, "PENDING");
        assertThat(suppressed(jdbc, insertedByOldWriter)).isFalse();
        assertThatThrownBy(() -> jdbc.update(
                        "update contract_ocr_documents set result_notification_suppressed = null where document_public_id = ?",
                        insertedByOldWriter))
                .isInstanceOf(DataIntegrityViolationException.class);
        assertThat(jdbc.queryForObject(
                        "select is_nullable from information_schema.columns where table_schema = 'public' "
                                + "and table_name = 'contract_ocr_documents' and column_name = 'result_notification_suppressed'",
                        String.class))
                .isEqualTo("NO");
        assertThat(suppressed(jdbc, insertedByOldWriter)).isFalse();
    }

    private static void migrate(String target) {
        PostgresFlywayTestFixture.configure()
                .dataSource(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword())
                .locations("classpath:db/migration")
                .target(target)
                .load()
                .migrate();
    }

    /** 이전 사용자 writer처럼 새 컬럼을 명시하지 않는다. 상태별 기존 행의 결과도 바꾸지 않아야 한다. */
    private static UUID insertDocument(JdbcTemplate jdbc, String decision) {
        UUID documentId = UUID.randomUUID();
        LocalDateTime now = LocalDateTime.of(2026, 10, 2, 0, 0);
        jdbc.update("""
                insert into contract_ocr_documents
                    (document_public_id, job_public_id, user_id, property_id, document_index, analysis_status,
                     decision_status, draft_revision, warning_count, row_version, created_at, updated_at)
                values (?, ?, 1, 1, 0, 'REVIEW_REQUIRED', ?, 0, 0, 0, ?, ?)
                """, documentId, UUID.randomUUID(), decision, now, now);
        return documentId;
    }

    private static boolean suppressed(JdbcTemplate jdbc, UUID documentId) {
        return jdbc.queryForObject(
                "select result_notification_suppressed from contract_ocr_documents where document_public_id = ?",
                Boolean.class,
                documentId);
    }
}
