package com.landy.core.feedback.infra.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.UUID;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.junit.jupiter.Testcontainers;

import com.landy.core.fixture.PostgresFlywayTestFixture;
import com.landy.core.fixture.SharedPostgres;

@Testcontainers(disabledWithoutDocker = true)
class UserFeedbackSchemaPostgresMigrationTest {

    private static final SharedPostgres.Database POSTGRES = SharedPostgres.newDatabase();

    private static JdbcClient jdbcClient;
    private static long activeUserId;
    private static long withdrawnUserId;

    @BeforeAll
    static void migrateAroundExistingUsers() {
        migrateTo("90");
        jdbcClient = JdbcClient.create(
                new DriverManagerDataSource(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword()));
        activeUserId = insertLegacyUser(false);
        withdrawnUserId = insertLegacyUser(true);
        migrateTo("91");
    }

    @Test
    void 취소_의견은_계약_ID없이_한_사용자에게_여러_행을_보관한다() {
        long userId = insertLegacyUser(false);

        insertFeedback(userId, "OTHER", null, false);
        insertFeedback(userId, null, "직접 입력한 이유", true);

        assertThat(jdbcClient.sql("""
                        SELECT reason, reason_detail, deleted_at FROM contract_registration_cancel_feedbacks
                        WHERE user_id = :userId ORDER BY contract_registration_cancel_feedback_id
                        """).param("userId", userId).query().listOfRows())
                .hasSize(2)
                .satisfies(rows -> {
                    assertThat(rows.getFirst().get("reason")).isEqualTo("OTHER");
                    assertThat(rows.getFirst().get("reason_detail")).isNull();
                    assertThat(rows.get(1).get("reason")).isNull();
                    assertThat(rows.get(1).get("reason_detail")).isEqualTo("직접 입력한 이유");
                    assertThat(rows.get(1).get("deleted_at")).isNotNull();
                });
    }

    @Test
    void 빈응답과_지원하지_않는_사유는_DB에서도_잘못된_행을_만들지_않는다() {
        assertThatThrownBy(() -> insertFeedback(activeUserId, null, null, false))
                .isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> insertFeedback(activeUserId, "UNKNOWN", null, false))
                .isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> jdbcClient
                        .sql("UPDATE users SET withdrawal_reason = 'UNKNOWN' WHERE user_id = :userId")
                        .param("userId", activeUserId)
                        .update())
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    private static void migrateTo(String version) {
        PostgresFlywayTestFixture.configure()
                .dataSource(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword())
                .locations("classpath:db/migration")
                .target(version)
                .load()
                .migrate();
    }

    private static long insertLegacyUser(boolean withdrawn) {
        return jdbcClient
                .sql("""
                        INSERT INTO users
                            (provider, email, user_status, notify_due, notify_overdue, notify_contract_expiry,
                             alimtalk_enabled, notify_contract_start, created_at, updated_at, deleted_at)
                        VALUES ('GOOGLE', :email, 'VERIFIED', TRUE, TRUE, TRUE, TRUE, FALSE,
                                TIMESTAMP '2020-01-01 09:00:00', TIMESTAMP '2020-01-01 09:00:00',
                                CASE WHEN :withdrawn THEN TIMESTAMP '2020-02-01 09:00:00' ELSE NULL END)
                        RETURNING user_id
                        """)
                .param("email", UUID.randomUUID() + "@example.com")
                .param("withdrawn", withdrawn)
                .query(Long.class)
                .single();
    }

    private static void insertFeedback(long userId, String reason, String detail, boolean deleted) {
        jdbcClient
                .sql("""
                        INSERT INTO contract_registration_cancel_feedbacks
                            (user_id, reason, reason_detail, created_at, updated_at, deleted_at)
                        VALUES (:userId, :reason, :detail, TIMESTAMP '2020-01-01 09:00:00',
                                TIMESTAMP '2020-01-01 09:00:00',
                                CASE WHEN :deleted THEN TIMESTAMP '2020-02-01 09:00:00' ELSE NULL END)
                        """)
                .param("userId", userId)
                .param("reason", reason)
                .param("detail", detail)
                .param("deleted", deleted)
                .update();
    }
}
