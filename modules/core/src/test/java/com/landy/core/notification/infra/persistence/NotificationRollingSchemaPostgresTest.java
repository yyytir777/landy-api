package com.landy.core.notification.infra.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.Map;

import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.FlywayException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.junit.jupiter.Testcontainers;

import com.landy.core.fixture.PostgresFlywayTestFixture;
import com.landy.core.fixture.SharedPostgres;

/** V57/V58 전환을 마친 이전 서버의 NULL 쓰기를 보존하고, 알 수 없는 주차 쓰기는 V66에서 중단한다. */
@Testcontainers(disabledWithoutDocker = true)
class NotificationRollingSchemaPostgresTest {

    // origin/develop의 Notification과 BaseEntity가 매핑하는 전체 컬럼이다.
    private static final String PREVIOUS_SERVER_SELECT = """
            SELECT notification_id, user_id, tenant_id, parking_contract_id, title, content, type,
                   target_date, days_after_due_date, sent_at, is_read, created_at, updated_at, deleted_at
            FROM notifications WHERE notification_id = ?
            """;
    private static final LocalDate TARGET_DATE = LocalDate.of(2026, 9, 19);
    private static final LocalDateTime CREATED_AT = TARGET_DATE.atTime(9, 0);

    private static final SharedPostgres.Database POSTGRES = SharedPostgres.newDatabase();

    private JdbcTemplate jdbc;

    @BeforeEach
    void migrateThroughPreviousVersion() {
        Flyway previous = flyway("65");
        previous.clean();
        previous.migrate();
        jdbc = new JdbcTemplate(
                new DriverManagerDataSource(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword()));
    }

    @Test
    void refusesUnknownNonNullParkingWritesWithoutLosingTheExistingRow() {
        // V57/V58 이후 정상 writer는 NULL만 쓴다. non-null은 호환 대상이 아니라 배포를 멈출 이상 데이터다.
        long notificationId = insertPreviousServerNotification(99L, TARGET_DATE);
        Map<String, Object> beforeMigration = readPreviousServerNotification(notificationId);

        assertThatThrownBy(() -> flyway("latest").migrate())
                .isInstanceOf(FlywayException.class)
                .hasStackTraceContaining("notifications.parking_contract_id still holds values");

        assertThat(readPreviousServerNotification(notificationId)).isEqualTo(beforeMigration);
        assertThat(flyway("65").info().current().getVersion().getVersion()).isEqualTo("65");
    }

    private long insertPreviousServerNotification(Long parkingContractId, LocalDate targetDate) {
        return jdbc.queryForObject(
                """
                INSERT INTO notifications
                    (user_id, tenant_id, parking_contract_id, title, content, type, target_date,
                     days_after_due_date, sent_at, is_read, created_at, updated_at, deleted_at)
                VALUES (1, 42, ?, '납부일 알림', '이전 서버가 저장한 알림', 'DUE', ?, 0, ?, true, ?, ?, NULL)
                RETURNING notification_id
                """, Long.class, parkingContractId, targetDate, CREATED_AT, CREATED_AT, CREATED_AT.plusMinutes(1));
    }

    private Map<String, Object> readPreviousServerNotification(long notificationId) {
        return jdbc.queryForMap(PREVIOUS_SERVER_SELECT, notificationId);
    }

    private Flyway flyway(String target) {
        return PostgresFlywayTestFixture.configure()
                .dataSource(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword())
                .locations("classpath:db/migration")
                .target(target)
                .cleanDisabled(false)
                .load();
    }
}
