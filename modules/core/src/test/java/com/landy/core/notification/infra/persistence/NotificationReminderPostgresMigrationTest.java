package com.landy.core.notification.infra.persistence;

import static org.assertj.core.api.Assertions.assertThat;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Types;
import java.time.LocalDate;

import org.flywaydb.core.api.MigrationVersion;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.testcontainers.junit.jupiter.Testcontainers;

import com.landy.core.fixture.SharedPostgres;

@Testcontainers(disabledWithoutDocker = true)
class NotificationReminderPostgresMigrationTest {

    private static final SharedPostgres.Database POSTGRES = SharedPostgres.newDatabase();

    private static long existingUserId;
    private static long allDisabledUserId;
    private static long noSettingsUserId;
    private static long onlySoftDeletedSettingsUserId;
    private static long enabledSettingUserId;
    private static long deletedUserId;

    @BeforeAll
    static void migrateWithExistingRows() throws SQLException {
        com.landy.core.fixture.PostgresFlywayTestFixture.configure()
                .dataSource(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword())
                .locations("classpath:db/migration")
                .target(MigrationVersion.fromVersion("25"))
                .load()
                .migrate();

        try (Connection connection = connection()) {
            existingUserId = insertExistingUser(connection);
            insertLegacyNotification(connection, "DUE", LocalDate.of(2026, 5, 5));
            insertLegacyNotification(connection, "OVERDUE", LocalDate.of(2026, 5, 5));
        }

        com.landy.core.fixture.PostgresFlywayTestFixture.configure()
                .dataSource(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword())
                .locations("classpath:db/migration")
                .target(MigrationVersion.fromVersion("32"))
                .load()
                .migrate();

        try (Connection connection = connection()) {
            allDisabledUserId = insertUser(connection, "all-disabled@example.com", true, false);
            insertSetting(connection, allDisabledUserId, 1, false, false);
            insertSetting(connection, allDisabledUserId, 2, false, false);
            insertSetting(connection, allDisabledUserId, 3, true, true);

            noSettingsUserId = insertUser(connection, "no-settings@example.com", true, false);

            onlySoftDeletedSettingsUserId = insertUser(connection, "soft-deleted-settings@example.com", true, false);
            insertSetting(connection, onlySoftDeletedSettingsUserId, 1, false, true);

            enabledSettingUserId = insertUser(connection, "enabled-setting@example.com", true, false);
            insertSetting(connection, enabledSettingUserId, 1, false, false);
            insertSetting(connection, enabledSettingUserId, 2, true, false);

            deletedUserId = insertUser(connection, "deleted-user@example.com", true, true);
            insertSetting(connection, deletedUserId, 1, false, false);
        }

        com.landy.core.fixture.PostgresFlywayTestFixture.configure()
                .dataSource(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword())
                .locations("classpath:db/migration")
                .load()
                .migrate();
    }

    @Test
    void daysAfterDueDateConstraintAllowsDailyOverdueValuesAndPreservesLegacyNull() throws SQLException {
        try (Connection connection = connection()) {
            insertNotification(connection, 20, "OVERDUE", LocalDate.of(2027, 1, 1), 4, false);
            insertNotification(connection, 20, "OVERDUE", LocalDate.of(2027, 1, 1), 8, false);
            insertNotification(connection, 20, "OVERDUE", LocalDate.of(2027, 1, 20), null, false);
            insertNotification(connection, 20, "DUE", LocalDate.of(2027, 1, 10), 0, false);
            insertNotification(connection, 20, "CUSTOM", LocalDate.of(2027, 1, 11), null, false);

            assertThat(insertFailureSqlState(connection, 20, "OVERDUE", LocalDate.of(2027, 1, 12), 0, false))
                    .isEqualTo("23514");
            assertThat(insertFailureSqlState(connection, 20, "OVERDUE", LocalDate.of(2027, 1, 13), -1, false))
                    .isEqualTo("23514");
            assertThat(insertFailureSqlState(connection, 20, "DUE", LocalDate.of(2027, 1, 14), 1, false))
                    .isEqualTo("23514");
            assertThat(insertFailureSqlState(connection, 20, "DUE", LocalDate.of(2027, 1, 16), null, false))
                    .isEqualTo("23514");
            assertThat(insertFailureSqlState(connection, 20, "CUSTOM", LocalDate.of(2027, 1, 15), 1, false))
                    .isEqualTo("23514");
        }
    }

    @Test
    void dedupIndexAllowsDifferentOffsetsAndRejectsSameOrLegacyEquivalentOffset() throws SQLException {
        try (Connection connection = connection()) {
            LocalDate dueDate = LocalDate.of(2026, 6, 5);
            insertNotification(connection, "OVERDUE", dueDate, 2);
            insertNotification(connection, "OVERDUE", dueDate, 3);

            assertThat(insertFailureSqlState(connection, "OVERDUE", dueDate, 3)).isEqualTo("23505");

            LocalDate rollingDeployDueDate = LocalDate.of(2026, 7, 5);
            insertNotification(connection, "OVERDUE", rollingDeployDueDate, null);
            assertThat(insertFailureSqlState(connection, "OVERDUE", rollingDeployDueDate, 1))
                    .isEqualTo("23505");
        }
    }

    @Test
    void contractStartIsDisabledForExistingUsersAndLegacyInserts() throws SQLException {
        try (Connection connection = connection()) {
            long legacyInsertedUser = insertUser(connection, "contract-start-default@example.com", true, false);
            try (PreparedStatement statement =
                    connection.prepareStatement("select notify_contract_start from users where user_id in (?, ?)")) {
                statement.setLong(1, existingUserId);
                statement.setLong(2, legacyInsertedUser);
                try (ResultSet result = statement.executeQuery()) {
                    int count = 0;
                    while (result.next()) {
                        assertThat(result.getObject(1)).isEqualTo(false);
                        count++;
                    }
                    assertThat(count).isEqualTo(2);
                }
            }
            insertNotification(connection, 269, "CONTRACT_STARTING", LocalDate.of(2026, 11, 7), null, false);
            assertThat(insertFailureSqlState(connection, 269, "CONTRACT_STARTING", LocalDate.of(2026, 11, 8), 1, false))
                    .isEqualTo("23514");
        }
    }

    private static long insertExistingUser(Connection connection) throws SQLException {
        return insertUser(connection, "notification@example.com", false, false);
    }

    private static long insertUser(Connection connection, String email, boolean notifyOverdue, boolean deleted)
            throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement("""
            insert into users (
                phone, provider, email, user_status, notify_due, notify_overdue, role,
                created_at, updated_at, deleted_at
            ) values (
                null, 'GOOGLE', ?, 'VERIFIED', true, ?, 'USER',
                now(), now(), case when ? then now() else null end
            ) returning user_id
            """)) {
            statement.setString(1, email);
            statement.setBoolean(2, notifyOverdue);
            statement.setBoolean(3, deleted);
            try (ResultSet result = statement.executeQuery()) {
                result.next();
                return result.getLong(1);
            }
        }
    }

    private static void insertNotification(
            Connection connection, String type, LocalDate targetDate, Integer daysAfterDueDate) throws SQLException {
        insertNotification(connection, existingUserId, 10, type, targetDate, daysAfterDueDate, false);
    }

    private static void insertNotification(
            Connection connection,
            long tenantId,
            String type,
            LocalDate targetDate,
            Integer daysAfterDueDate,
            boolean deleted)
            throws SQLException {
        insertNotification(connection, existingUserId, tenantId, type, targetDate, daysAfterDueDate, deleted);
    }

    private static void insertNotification(
            Connection connection,
            long userId,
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
            statement.setLong(1, userId);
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

    private static void insertLegacyNotification(Connection connection, String type, LocalDate targetDate)
            throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement("""
            insert into notifications (
                user_id, tenant_id, title, content, type, target_date,
                sent_at, is_read, created_at, updated_at
            ) values (?, 10, 'title', 'content', ?, ?, now(), false, now(), now())
            """)) {
            statement.setLong(1, existingUserId);
            statement.setString(2, type);
            statement.setObject(3, targetDate);
            statement.executeUpdate();
        }
    }

    private static String insertFailureSqlState(
            Connection connection, String type, LocalDate targetDate, Integer daysAfterDueDate) {
        return insertFailureSqlState(connection, 10, type, targetDate, daysAfterDueDate, false);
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

    private static void insertSetting(
            Connection connection, long userId, int daysAfterDueDate, boolean enabled, boolean deleted)
            throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement("""
            insert into user_overdue_reminder_settings (
                user_id, days_after_due_date, enabled, created_at, updated_at, deleted_at
            ) values (?, ?, ?, now(), now(), case when ? then now() else null end)
            """)) {
            statement.setLong(1, userId);
            statement.setInt(2, daysAfterDueDate);
            statement.setBoolean(3, enabled);
            statement.setBoolean(4, deleted);
            statement.executeUpdate();
        }
    }

    private static Connection connection() throws SQLException {
        return DriverManager.getConnection(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
    }
}
