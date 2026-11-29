package com.landy.core.rental.contract.infra.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.UUID;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.testcontainers.junit.jupiter.Testcontainers;

import com.landy.core.fixture.SharedPostgres;

@Testcontainers(disabledWithoutDocker = true)
class ContractOcrPostgresConcurrencyTest {

    private static final SharedPostgres.Database POSTGRES = SharedPostgres.newDatabase();

    @BeforeAll
    static void migrate() {
        com.landy.core.fixture.PostgresFlywayTestFixture.configure()
                .dataSource(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword())
                .locations("classpath:db/migration")
                .load()
                .migrate();
    }

    @BeforeEach
    void cleanOcrRows() throws SQLException {
        try (Connection connection = connection();
                Statement statement = connection.createStatement()) {
            statement.execute("""
                    truncate table
                        contract_ocr_attempts,
                        contract_sources,
                        contract_documents,
                        contract_uploads,
                        contract_idempotency_receipts
                    restart identity cascade
                    """);
        }
    }

    @Test
    @DisplayName("같은 사용자·operation·key receipt는 resource가 달라도 하나만 남긴다")
    void idempotencyReceiptIsUniquePerScopeUserAndKey() throws SQLException {
        // resource_public_id를 매번 다르게 넣어 V23의 key(scope, user_id, idempotency_key_hash)를 고정한다.
        try (Connection first = connection()) {
            insertReceipt(first, UUID.randomUUID());
        }
        try (Connection second = connection()) {
            assertThatThrownBy(() -> insertReceipt(second, UUID.randomUUID()))
                    .isInstanceOfSatisfying(
                            SQLException.class,
                            exception -> assertThat(exception.getSQLState()).isEqualTo("23505"));
        }
        assertThat(count("contract_idempotency_receipts")).isEqualTo(1);

        // unique index는 deleted_at IS NULL 행에만 걸리므로 soft delete 뒤에는 같은 key를 다시 받는다.
        try (Connection connection = connection();
                Statement statement = connection.createStatement()) {
            statement.executeUpdate("update contract_idempotency_receipts set deleted_at = now()");
        }
        try (Connection connection = connection()) {
            insertReceipt(connection, UUID.randomUUID());
        }
        assertThat(count("contract_idempotency_receipts")).isEqualTo(2);
    }

    @Test
    @DisplayName("document의 현재 attempt 상태는 FINALIZING을 허용한다")
    void documentAttemptStatusAllowsFinalizing() throws SQLException {
        try (Connection connection = connection();
                PreparedStatement statement = connection.prepareStatement("""
                        insert into contract_documents (
                            document_public_id, job_public_id, user_id, property_id, document_index,
                            analysis_status, analysis_stage, decision_status,
                            current_attempt_public_id, current_attempt_status,
                            draft_revision, warning_count, created_at, updated_at
                        ) values (?, ?, 7, 11, 0, 'STORING', 'STORAGE', 'PENDING', ?, 'FINALIZING', 0, 0, now(), now())
                        """)) {
            statement.setObject(1, UUID.randomUUID());
            statement.setObject(2, UUID.randomUUID());
            statement.setObject(3, UUID.randomUUID());

            assertThat(statement.executeUpdate()).isEqualTo(1);
        }
    }

    private void insertReceipt(Connection connection, UUID resourceId) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement("""
                insert into contract_idempotency_receipts (
                    scope, user_id, resource_public_id, idempotency_key_hash, payload_hash,
                    response_resource_public_id, expires_at, created_at, updated_at
                ) values ('JOB_CREATE', 7, ?, 'same-key', 'same-payload', ?, now() + interval '24 hours', now(), now())
                """)) {
            statement.setObject(1, resourceId);
            statement.setObject(2, resourceId);
            statement.executeUpdate();
        }
    }

    private long count(String table) throws SQLException {
        if (!table.equals("contract_idempotency_receipts")) {
            throw new IllegalArgumentException("허용되지 않은 table입니다.");
        }
        try (Connection connection = connection();
                Statement statement = connection.createStatement();
                ResultSet result = statement.executeQuery("select count(*) from " + table)) {
            assertThat(result.next()).isTrue();
            return result.getLong(1);
        }
    }

    private Connection connection() throws SQLException {
        return DriverManager.getConnection(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
    }
}
