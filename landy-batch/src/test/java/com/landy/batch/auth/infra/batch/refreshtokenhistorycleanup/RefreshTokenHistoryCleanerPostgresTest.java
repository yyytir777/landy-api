package com.landy.batch.auth.infra.batch.refreshtokenhistorycleanup;

import static org.assertj.core.api.Assertions.assertThat;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import javax.sql.DataSource;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.SpringBootConfiguration;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.persistence.autoconfigure.EntityScan;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.data.jpa.repository.config.EnableJpaRepositories;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.EnableTransactionManagement;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.junit.jupiter.Testcontainers;

import com.landy.batch.auth.infra.batch.persistence.RefreshTokenHistoryCleanupRepository;
import com.landy.core.auth.domain.entity.RefreshToken;
import com.landy.core.fixture.SharedPostgres;

/** 배치가 소유한 만료 refresh token 정리가 Flyway 스키마에서 묶음별 독립 커밋·SKIP LOCKED·만료 인덱스를 지키는지 검증한다. */
@Testcontainers(disabledWithoutDocker = true)
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@org.springframework.test.context.ActiveProfiles("test")
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.NONE,
        classes = RefreshTokenHistoryCleanerPostgresTest.TestApplication.class,
        properties = {
            "spring.config.import=classpath:landy-runtime.yml,classpath:landy-test.yml",
            "spring.flyway.enabled=true",
            "spring.jpa.hibernate.ddl-auto=none",
            "spring.batch.jdbc.initialize-schema=never",
            "spring.datasource.hikari.maximum-pool-size=4"
        })
class RefreshTokenHistoryCleanerPostgresTest {

    // 정리 대상은 user_id를 FK로 묶지 않으므로 사용자 행 없이 임의 소유자로 이력을 만든다.
    private static final long USER_ID = 1L;

    private static final SharedPostgres.Database POSTGRES = SharedPostgres.newDatabase();

    @DynamicPropertySource
    static void registerPostgresProperties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
        registry.add("spring.datasource.driver-class-name", () -> "org.postgresql.Driver");
    }

    @Autowired
    private RefreshTokenHistoryCleaner refreshTokenHistoryCleaner;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private DataSource dataSource;

    @Autowired
    private PlatformTransactionManager transactionManager;

    @BeforeEach
    void cleanDatabase() {
        jdbcTemplate.update("DELETE FROM refresh_tokens");
    }

    @Test
    void cleanupHardDeletesExpiredRowsRegardlessOfActiveStateInBoundedBatches() {
        LocalDateTime now = LocalDateTime.now(ZoneId.of("Asia/Seoul"));
        insertRefreshToken("expired-history-1", now.minusHours(2), now.minusHours(1));
        insertRefreshToken("expired-history-2", now.minusHours(1), now.minusMinutes(30));
        insertRefreshToken("future-history", now.plusHours(1), now.minusMinutes(10));
        insertRefreshToken("expired-active", now.minusHours(1), null);

        assertThat(refreshTokenHistoryCleaner.deleteExpiredTokens(now, 1)).isEqualTo(1);
        assertThat(refreshTokenHistoryCleaner.deleteExpiredTokens(now, 1)).isEqualTo(1);
        assertThat(refreshTokenHistoryCleaner.deleteExpiredTokens(now, 1)).isEqualTo(1);
        assertThat(refreshTokenHistoryCleaner.deleteExpiredTokens(now, 1)).isZero();

        assertThat(tokenRowCount("expired-history-1")).isZero();
        assertThat(tokenRowCount("expired-history-2")).isZero();
        assertThat(tokenRowCount("future-history")).isEqualTo(1);
        assertThat(tokenRowCount("expired-active")).isZero();
    }

    @Test
    void cleanupCommitsEachBatchEvenWhenCallerRollsBack() {
        LocalDateTime expiredBefore = LocalDateTime.now(ZoneId.of("Asia/Seoul"));
        insertRefreshToken("independently-committed-cleanup", expiredBefore.minusHours(1), null);
        assertThat(refreshTokenHistoryCleaner.hasExpiredTokens(expiredBefore)).isTrue();

        new TransactionTemplate(transactionManager).executeWithoutResult(transaction -> {
            assertThat(refreshTokenHistoryCleaner.deleteExpiredTokens(expiredBefore, 1))
                    .isEqualTo(1);
            transaction.setRollbackOnly();
        });

        assertThat(tokenRowCount("independently-committed-cleanup")).isZero();
        assertThat(refreshTokenHistoryCleaner.hasExpiredTokens(expiredBefore)).isFalse();
    }

    @Test
    void cleanupSkipsHistoryLockedByAnotherInstance() throws Exception {
        LocalDateTime now = LocalDateTime.now(ZoneId.of("Asia/Seoul"));
        insertRefreshToken("locked-expired-history", now.minusHours(2), now.minusHours(1));
        insertRefreshToken("free-expired-history", now.minusHours(1), now.minusMinutes(30));

        ExecutorService executor = Executors.newSingleThreadExecutor();
        try (Connection lockHolder = dataSource.getConnection()) {
            lockHolder.setAutoCommit(false);
            lockRefreshToken(lockHolder, "locked-expired-history");

            Future<Integer> cleanup = executor.submit(() -> refreshTokenHistoryCleaner.deleteExpiredTokens(now, 10));
            assertThat(cleanup.get(5, TimeUnit.SECONDS)).isEqualTo(1);
            assertThat(tokenRowCount("locked-expired-history")).isEqualTo(1);
            assertThat(tokenRowCount("free-expired-history")).isZero();

            lockHolder.commit();
            assertThat(refreshTokenHistoryCleaner.deleteExpiredTokens(now, 10)).isEqualTo(1);
            assertThat(tokenRowCount("locked-expired-history")).isZero();
        } finally {
            executor.shutdownNow();
        }
    }

    @Test
    void flywayCreatesExpiryCleanupIndex() {
        assertThat(jdbcTemplate.queryForObject("""
                        SELECT indexdef
                        FROM pg_indexes
                        WHERE schemaname = current_schema()
                          AND tablename = 'refresh_tokens'
                          AND indexname = 'ix_refresh_tokens_expires_all'
                        """, String.class))
                .contains("(expires_at, refresh_token_id)")
                .doesNotContain("WHERE");
        assertThat(jdbcTemplate.queryForObject("""
                        SELECT count(*)
                        FROM pg_indexes
                        WHERE schemaname = current_schema()
                          AND tablename = 'refresh_tokens'
                          AND indexname = 'ix_refresh_tokens_expires'
                        """, Long.class)).isZero();
        assertThat(jdbcTemplate.queryForList("""
                        SELECT index_class.relname
                        FROM pg_index index_entry
                        JOIN pg_class index_class ON index_class.oid = index_entry.indexrelid
                        WHERE index_class.relname = 'ix_refresh_tokens_expires_all'
                          AND index_entry.indisvalid
                          AND index_entry.indisready
                        ORDER BY index_class.relname
                        """, String.class)).containsExactly("ix_refresh_tokens_expires_all");
        assertThat(jdbcTemplate.queryForObject(
                        "SELECT success FROM flyway_schema_history WHERE version = '44'", Boolean.class))
                .isTrue();

        assertThat(explainWithSequentialScanDisabled("""
                        SELECT refresh_token_id
                        FROM refresh_tokens
                        WHERE expires_at <= ?
                        ORDER BY expires_at ASC, refresh_token_id ASC
                        FOR UPDATE SKIP LOCKED
                        LIMIT ?
                        """, LocalDateTime.now(ZoneId.of("Asia/Seoul")), 500))
                .contains("ix_refresh_tokens_expires_all");
    }

    private long tokenRowCount(String tokenValue) {
        return jdbcTemplate.queryForObject(
                "SELECT count(*) FROM refresh_tokens WHERE token_value = ?", Long.class, tokenValue);
    }

    private void insertRefreshToken(String tokenValue, LocalDateTime expiresAt, LocalDateTime deletedAt) {
        jdbcTemplate.update("""
                INSERT INTO refresh_tokens (
                    user_id, token_value, expires_at, created_at, updated_at, deleted_at
                ) VALUES (?, ?, ?, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP, ?)
                """, USER_ID, tokenValue, expiresAt, deletedAt);
    }

    private void lockRefreshToken(Connection connection, String tokenValue) throws Exception {
        try (PreparedStatement statement = connection.prepareStatement(
                "SELECT refresh_token_id FROM refresh_tokens WHERE token_value = ? FOR UPDATE")) {
            statement.setString(1, tokenValue);
            assertThat(statement.executeQuery().next()).isTrue();
        }
    }

    private String explainWithSequentialScanDisabled(String sql, Object... parameters) {
        try (Connection connection = dataSource.getConnection();
                java.sql.Statement setting = connection.createStatement()) {
            setting.execute("SET enable_seqscan = off");
            try (PreparedStatement statement = connection.prepareStatement("EXPLAIN " + sql)) {
                for (int index = 0; index < parameters.length; index++) {
                    statement.setObject(index + 1, parameters[index]);
                }
                try (java.sql.ResultSet resultSet = statement.executeQuery()) {
                    StringBuilder plan = new StringBuilder();
                    while (resultSet.next()) {
                        plan.append(resultSet.getString(1)).append('\n');
                    }
                    return plan.toString();
                }
            } finally {
                setting.execute("RESET enable_seqscan");
            }
        } catch (SQLException e) {
            throw new IllegalStateException("failed to inspect PostgreSQL refresh cleanup query plan", e);
        }
    }

    @SpringBootConfiguration
    @EnableAutoConfiguration
    @EnableTransactionManagement
    @EnableJpaRepositories(basePackageClasses = RefreshTokenHistoryCleanupRepository.class)
    @EntityScan(basePackageClasses = RefreshToken.class)
    @Import(RefreshTokenHistoryCleaner.class)
    static class TestApplication {}
}
