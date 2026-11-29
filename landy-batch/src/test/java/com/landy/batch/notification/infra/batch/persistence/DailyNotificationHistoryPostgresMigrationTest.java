package com.landy.batch.notification.infra.batch.persistence;

import static org.assertj.core.api.Assertions.assertThat;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Types;
import java.time.LocalDate;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.testcontainers.junit.jupiter.Testcontainers;

import com.landy.core.fixture.PostgresFlywayTestFixture;
import com.landy.core.fixture.SharedPostgres;

/**
 * 일일 예약 알림 Job이 기대는 스키마를 실제 마이그레이션으로 확인한다.
 *
 * <p>미납 알림의 생성일 중복 방지 인덱스는 {@link DailyNotificationHistoryRepository#findOverdueTenantIdsGeneratedOn}과 같은
 * 식으로 재실행 중복을 막고, 사용자 keyset 인덱스는 coordinator의 대상 사용자 순회를 받친다.
 */
@Testcontainers(disabledWithoutDocker = true)
class DailyNotificationHistoryPostgresMigrationTest {

    private static final long USER_ID = 1L;

    private static final SharedPostgres.Database POSTGRES = SharedPostgres.newDatabase();

    @BeforeAll
    static void migrate() {
        PostgresFlywayTestFixture.configure()
                .dataSource(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword())
                .locations("classpath:db/migration")
                .load()
                .migrate();
    }

    @Test
    void dailyDedupRejectsSameGenerationDateAndAllowsNextDateOrDifferentTenant() throws SQLException {
        try (Connection connection = connection()) {
            insertNotification(connection, 100, "OVERDUE", LocalDate.of(2027, 2, 1), 3, false);

            assertThat(insertFailureSqlState(connection, 100, "OVERDUE", LocalDate.of(2027, 2, 2), 2, false))
                    .isEqualTo("23505");

            insertNotification(connection, 100, "OVERDUE", LocalDate.of(2027, 2, 2), 3, false);
            insertNotification(connection, 101, "OVERDUE", LocalDate.of(2027, 2, 2), 2, false);
        }
    }

    @Test
    void dailyDedupIncludesSoftDeletedAndLegacyNullNotifications() throws SQLException {
        try (Connection connection = connection()) {
            insertNotification(connection, 200, "OVERDUE", LocalDate.of(2027, 3, 1), 3, true);
            assertThat(insertFailureSqlState(connection, 200, "OVERDUE", LocalDate.of(2027, 3, 2), 2, false))
                    .isEqualTo("23505");

            insertNotification(connection, 300, "OVERDUE", LocalDate.of(2027, 4, 1), null, false);
            assertThat(insertFailureSqlState(connection, 300, "OVERDUE", LocalDate.of(2027, 3, 31), 2, false))
                    .isEqualTo("23505");
        }
    }

    @Test
    void notificationCoordinatorKeysetIndexCoversUserIdAndEnabledTenantPredicate() throws SQLException {
        try (Connection connection = connection();
                PreparedStatement statement = connection.prepareStatement("""
                    select indexed_attribute.attname as indexed_column,
                           pg_get_expr(index_metadata.indpred, index_metadata.indrelid) as predicate
                    from pg_index index_metadata
                    join pg_class index_relation
                      on index_relation.oid = index_metadata.indexrelid
                    join pg_namespace index_namespace
                      on index_namespace.oid = index_relation.relnamespace
                    join pg_class table_relation
                      on table_relation.oid = index_metadata.indrelid
                    join pg_attribute indexed_attribute
                      on indexed_attribute.attrelid = table_relation.oid
                     and indexed_attribute.attnum = index_metadata.indkey[0]
                    where index_namespace.nspname = 'public'
                      and index_relation.relname = 'ix_tenants_notification_enabled_user'
                      and table_relation.relname = 'tenants'
                      and index_metadata.indnkeyatts = 1
                    """)) {
            try (ResultSet result = statement.executeQuery()) {
                assertThat(result.next()).isTrue();
                assertThat(result.getString("indexed_column")).isEqualTo("user_id");
                assertThat(result.getString("predicate"))
                        .contains("deleted_at IS NULL")
                        .contains("notify_enabled = true");
                assertThat(result.next()).isFalse();
            }
        }
    }

    private static void insertNotification(
            Connection connection,
            long tenantId,
            String type,
            LocalDate targetDate,
            Integer daysAfterDueDate,
            boolean deleted)
            throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement("""
            insert into notifications (
                user_id, tenant_id, title, content, type, target_date, days_after_due_date,
                sent_at, is_read, created_at, updated_at, deleted_at
            ) values (?, ?, 'title', 'content', ?, ?, ?, now(), false, now(), now(),
                case when ? then now() else null end)
            """)) {
            statement.setLong(1, USER_ID);
            statement.setLong(2, tenantId);
            statement.setString(3, type);
            statement.setObject(4, targetDate);
            if (daysAfterDueDate == null) {
                statement.setNull(5, Types.INTEGER);
            } else {
                statement.setInt(5, daysAfterDueDate);
            }
            statement.setBoolean(6, deleted);
            statement.executeUpdate();
        }
    }

    private static String insertFailureSqlState(
            Connection connection,
            long tenantId,
            String type,
            LocalDate targetDate,
            Integer daysAfterDueDate,
            boolean deleted) {
        try {
            insertNotification(connection, tenantId, type, targetDate, daysAfterDueDate, deleted);
            return null;
        } catch (SQLException exception) {
            return exception.getSQLState();
        }
    }

    private static Connection connection() throws SQLException {
        return DriverManager.getConnection(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
    }
}
