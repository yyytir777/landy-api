package com.landy.core.subscription.infra.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Savepoint;
import java.time.OffsetDateTime;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;

import org.flywaydb.core.api.MigrationVersion;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.testcontainers.junit.jupiter.Testcontainers;

import com.landy.core.fixture.PostgresFlywayTestFixture;
import com.landy.core.fixture.SharedPostgres;

/** 같은 PostgreSQL·마이그레이션 준비를 재사용하고 각 사례의 데이터는 롤백한다. Boot·JPA context를 띄우지 않는다. */
@Testcontainers(disabledWithoutDocker = true)
class SubscriptionMigrationPostgresTest {

    private static final SharedPostgres.Database POSTGRES = SharedPostgres.newDatabase();

    private static final OffsetDateTime START = OffsetDateTime.parse("2026-10-06T09:00:00+09:00");
    private static final List<String> SUBSCRIPTION_TABLES = List.of(
            "subscription_grants",
            "store_subscriptions",
            "subscription_sync_requests",
            "revenuecat_webhook_events",
            "subscription_ownership_operations",
            "subscription_sync_receipts");

    private static long legacyUserId;
    private static long deletedLegacyUserId;
    private Connection connection;

    @BeforeAll
    static void migrateAroundLegacyUsers() throws SQLException {
        migrateTo("91");
        try (Connection seed = openConnection()) {
            legacyUserId = insertLegacyUser(seed);
            deletedLegacyUserId = insertLegacyUser(seed);
            try (PreparedStatement statement =
                    seed.prepareStatement("update users set deleted_at=now() where user_id=?")) {
                statement.setLong(1, deletedLegacyUserId);
                statement.executeUpdate();
            }
        }
        migrateTo("92");
    }

    @BeforeEach
    void beginCase() throws SQLException {
        connection = openConnection();
        connection.setAutoCommit(false);
    }

    @AfterEach
    void rollbackCase() throws SQLException {
        if (connection != null) {
            try {
                connection.rollback();
            } finally {
                connection.close();
            }
        }
    }

    @Test
    @DisplayName("V92는 삭제 계정까지 UUID를 채우며 이후 구버전 가입 INSERT에도 UUID 기본값을 제공한다")
    void backfillsAllExistingUsersAndSupportsOldWriterAfterMigration() throws SQLException {
        UUID activeUuid = userUuid(legacyUserId);
        UUID deletedUuid = userUuid(deletedLegacyUserId);
        long oldWriterUserId = insertLegacyUser(connection);
        UUID newUuid = userUuid(oldWriterUserId);

        assertThat(activeUuid).isNotNull();
        assertThat(deletedUuid).isNotNull().isNotEqualTo(activeUuid);
        assertThat(newUuid).isNotNull().isNotIn(activeUuid, deletedUuid);
        try (PreparedStatement statement = connection.prepareStatement("""
                select is_nullable, column_default from information_schema.columns
                where table_schema='public' and table_name='users' and column_name='user_uuid'
                """);
                ResultSet result = statement.executeQuery()) {
            assertThat(result.next()).isTrue();
            assertThat(result.getString("is_nullable")).isEqualTo("NO");
            assertThat(result.getString("column_default")).contains("gen_random_uuid()");
        }
        expectRejected(() -> updateUuid(oldWriterUserId, activeUuid), "23505");
        expectRejected(() -> updateUuid(oldWriterUserId, deletedUuid), "23505");
        expectRejected(() -> updateUuid(oldWriterUserId, null), "23502");
    }

    @Test
    @DisplayName("운영 SQL은 유효한 기간제·영구·관리자·이관 혜택을 저장하고 잘못된 기간을 거부한다")
    void acceptsValidGrantSourcesAndRejectsInvalidPeriodAndEntitlement() throws SQLException {
        long periodGrant = insertGrant(Map.of());
        Map<String, Object> permanent = new LinkedHashMap<>(Map.of("permanent", true));
        permanent.put("expires_at", null);
        long permanentGrant = insertGrant(permanent);
        assertThat(periodGrant).isPositive();
        assertThat(permanentGrant).isPositive().isNotEqualTo(periodGrant);
        assertThat(insertGrant(Map.of("created_by_kind", "ADMIN", "created_by_admin_id", 123L)))
                .isPositive();
        assertThat(insertGrant(Map.of("created_by_kind", "MIGRATION", "created_by_operator", "existing-user-campaign")))
                .isPositive();
        expectRejected(() -> insertGrant(Map.of("permanent", true)), "23514");
        expectRejected(() -> insertGrant(Collections.singletonMap("expires_at", null)), "23514");
        expectRejected(() -> insertGrant(Map.of("expires_at", START)), "23514");
        expectRejected(() -> insertGrant(Map.of("expires_at", START.minusSeconds(1))), "23514");
        expectRejected(() -> insertGrant(Map.of("entitlement_key", "ADS")), "23514");
    }

    @Test
    @DisplayName("혜택 부여는 필수 행위자·사유·요청키를 남기고 회수 시에도 사유를 요구한다")
    void rejectsMissingAuditIdentityReasonAndRequestKey() throws SQLException {
        expectRejected(() -> insertGrant(Map.of("created_by_kind", "CLIENT")), "23514");
        expectRejected(() -> insertGrant(Map.of("created_by_kind", "ADMIN")), "23514");
        expectRejected(() -> insertGrant(Collections.singletonMap("created_by_operator", null)), "23514");
        expectRejected(() -> insertGrant(Map.of("created_by_operator", "   ")), "23514");
        expectRejected(() -> insertGrant(Map.of("reason", "   ")), "23514");
        expectRejected(() -> insertGrant(Map.of("request_key", "   ")), "23514");
        expectRejected(() -> insertGrant(Collections.singletonMap("reason", null)), "23502");
        expectRejected(() -> insertGrant(Collections.singletonMap("request_key", null)), "23502");
        expectRejected(() -> insertGrant(Map.of("revoked_at", START.plusDays(1))), "23514");
        expectRejected(() -> insertGrant(Map.of("revoked_at", START.plusDays(1), "revoke_reason", " ")), "23514");
        assertThat(insertGrant(Map.of("revoked_at", START.plusDays(1), "revoke_reason", "운영 부여 회수")))
                .isPositive();
        long grantId = insertGrant(Map.of());
        expectRejected(
                () -> {
                    try (PreparedStatement statement = connection.prepareStatement(
                            "update subscription_grants set revoked_at=now() where subscription_grant_id=?")) {
                        statement.setLong(1, grantId);
                        statement.executeUpdate();
                    }
                },
                "23514");
    }

    @Test
    @DisplayName("회수·삭제한 grant도 같은 사용자 요청키를 다시 사용하지 못하며 다른 사용자 요청키는 분리된다")
    void grantIdempotencyIncludesSoftDeletedHistory() throws SQLException {
        String requestKey = UUID.randomUUID().toString();
        long grantId = insertGrant(Map.of("request_key", requestKey));
        try (PreparedStatement statement = connection.prepareStatement("""
                update subscription_grants set revoked_at=now(), revoke_reason='회수', deleted_at=now()
                where subscription_grant_id=?
                """)) {
            statement.setLong(1, grantId);
            statement.executeUpdate();
        }
        expectRejected(() -> insertGrant(Map.of("request_key", requestKey)), "23505");
        long otherUser = insertLegacyUser(connection);
        assertThat(insertGrant(Map.of("user_id", otherUser, "request_key", requestKey)))
                .isPositive();
    }

    @Test
    @DisplayName("스토어 원천은 삭제 행을 포함해 환경별 한 owner 행만 허용하고 sandbox와 production을 분리한다")
    void storeSourceIdentityCannotBeDuplicatedByAnotherOwnerOrAfterSoftDelete() throws SQLException {
        long subscriptionId = insertStore(legacyUserId, "PRODUCTION");
        long otherUser = insertLegacyUser(connection);
        expectRejected(() -> insertStore(otherUser, "PRODUCTION"), "23505");
        try (PreparedStatement statement = connection.prepareStatement(
                "update store_subscriptions set deleted_at=now() where store_subscription_id=?")) {
            statement.setLong(1, subscriptionId);
            statement.executeUpdate();
        }
        expectRejected(() -> insertStore(otherUser, "PRODUCTION"), "23505");
        assertThat(insertStore(otherUser, "SANDBOX")).isPositive();
    }

    @Test
    @DisplayName("새 구독 테이블은 논리 FK만 사용하고 공급자 시각은 TIMESTAMPTZ·감사 시각은 TIMESTAMP다")
    void logicalReferencesAndTimestampTypesMatchTheRuntimeContracts() throws SQLException {
        Map<String, String> types = new LinkedHashMap<>();
        try (PreparedStatement statement = connection.prepareStatement("""
                select table_name, column_name, data_type from information_schema.columns
                where table_schema='public' and table_name=any(?)
                """)) {
            statement.setArray(1, connection.createArrayOf("varchar", SUBSCRIPTION_TABLES.toArray()));
            try (ResultSet result = statement.executeQuery()) {
                while (result.next())
                    types.put(
                            result.getString("table_name") + "." + result.getString("column_name"),
                            result.getString("data_type"));
            }
        }
        for (String table : SUBSCRIPTION_TABLES) {
            for (String column : List.of("created_at", "updated_at", "deleted_at")) {
                assertThat(types.get(table + "." + column))
                        .as(table + "." + column)
                        .isEqualTo("timestamp without time zone");
            }
        }
        for (String column : List.of(
                "subscription_grants.starts_at",
                "subscription_grants.expires_at",
                "subscription_grants.revoked_at",
                "store_subscriptions.current_period_end",
                "store_subscriptions.access_end",
                "store_subscriptions.verified_access_until",
                "store_subscriptions.fetched_at",
                "subscription_sync_requests.lease_until",
                "subscription_sync_requests.next_attempt_at",
                "subscription_sync_requests.last_success_at",
                "subscription_ownership_operations.lease_until",
                "subscription_ownership_operations.next_attempt_at")) {
            assertThat(types.get(column)).as(column).isEqualTo("timestamp with time zone");
        }
        try (PreparedStatement statement = connection.prepareStatement("""
                select count(*) from information_schema.table_constraints
                where table_schema='public' and constraint_type='FOREIGN KEY' and table_name=any(?)
                """)) {
            statement.setArray(1, connection.createArrayOf("varchar", SUBSCRIPTION_TABLES.toArray()));
            try (ResultSet result = statement.executeQuery()) {
                assertThat(result.next()).isTrue();
                assertThat(result.getLong(1)).isZero();
            }
        }
        long grantId = insertGrant(Map.of());
        try (PreparedStatement statement = connection.prepareStatement(
                "select starts_at from subscription_grants where subscription_grant_id=?")) {
            statement.setLong(1, grantId);
            try (ResultSet result = statement.executeQuery()) {
                assertThat(result.next()).isTrue();
                assertThat(result.getObject(1, OffsetDateTime.class).toInstant())
                        .isEqualTo(START.toInstant());
            }
        }
    }

    private long insertGrant(Map<String, Object> overrides) throws SQLException {
        Map<String, Object> values = new LinkedHashMap<>();
        values.put("user_id", legacyUserId);
        values.put("entitlement_key", "PRO");
        values.put("starts_at", START);
        values.put("expires_at", START.plusMonths(1));
        values.put("permanent", false);
        values.put("created_by_kind", "DB_OPERATOR");
        values.put("created_by_admin_id", null);
        values.put("created_by_operator", "migration-test");
        values.put("reason", "구독 도입 검증");
        values.put("request_key", UUID.randomUUID().toString());
        values.put("revoked_at", null);
        values.put("revoke_reason", null);
        values.putAll(overrides);
        // 컬럼 이름은 이 테스트의 상수만 사용한다. 값은 JDBC 인자로 전달한다.
        String placeholders = values.keySet().stream().map(ignored -> "?").collect(Collectors.joining(","));
        try (PreparedStatement statement =
                connection.prepareStatement("insert into subscription_grants (" + String.join(",", values.keySet())
                        + ") values (" + placeholders + ") returning subscription_grant_id")) {
            int index = 1;
            for (Object value : values.values()) statement.setObject(index++, value);
            try (ResultSet result = statement.executeQuery()) {
                result.next();
                return result.getLong(1);
            }
        }
    }

    private long insertStore(long userId, String environment) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement("""
                insert into store_subscriptions (user_id,environment,revenuecat_subscription_id,product_id,
                  product_identifier,plan,store,status,gives_access,auto_renewal_status,fetched_at,applied_generation)
                values (?,?,'rc-subscription-1','rc-product-monthly','landy_pro:monthly','MONTHLY','play_store',
                  'ACTIVE',true,'WILL_RENEW',?,1) returning store_subscription_id
                """)) {
            statement.setLong(1, userId);
            statement.setString(2, environment);
            statement.setObject(3, START);
            try (ResultSet result = statement.executeQuery()) {
                result.next();
                return result.getLong(1);
            }
        }
    }

    private UUID userUuid(long userId) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement("select user_uuid from users where user_id=?")) {
            statement.setLong(1, userId);
            try (ResultSet result = statement.executeQuery()) {
                result.next();
                return result.getObject(1, UUID.class);
            }
        }
    }

    private void updateUuid(long userId, UUID uuid) throws SQLException {
        try (PreparedStatement statement =
                connection.prepareStatement("update users set user_uuid=? where user_id=?")) {
            statement.setObject(1, uuid);
            statement.setLong(2, userId);
            statement.executeUpdate();
        }
    }

    private void expectRejected(SqlAction action, String sqlState) throws SQLException {
        Savepoint savepoint = connection.setSavepoint();
        try {
            SQLException failure = assertThrows(SQLException.class, action::run);
            assertThat(failure.getSQLState()).isEqualTo(sqlState);
        } finally {
            connection.rollback(savepoint);
            connection.releaseSavepoint(savepoint);
        }
    }

    private static long insertLegacyUser(Connection target) throws SQLException {
        try (PreparedStatement statement = target.prepareStatement("""
                insert into users(provider,email,user_status,notify_due,notify_overdue,role,created_at,updated_at)
                values ('GOOGLE',?,'VERIFIED',true,true,'USER',now(),now()) returning user_id
                """)) {
            statement.setString(1, UUID.randomUUID() + "@example.test");
            try (ResultSet result = statement.executeQuery()) {
                result.next();
                return result.getLong(1);
            }
        }
    }

    private static void migrateTo(String version) {
        PostgresFlywayTestFixture.configure()
                .dataSource(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword())
                .locations("classpath:db/migration")
                .target(MigrationVersion.fromVersion(version))
                .load()
                .migrate();
    }

    private static Connection openConnection() throws SQLException {
        return DriverManager.getConnection(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
    }

    @FunctionalInterface
    private interface SqlAction {
        void run() throws SQLException;
    }
}
