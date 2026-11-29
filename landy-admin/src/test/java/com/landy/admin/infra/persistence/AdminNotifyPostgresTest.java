package com.landy.admin.infra.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.hibernate.Session;
import org.hibernate.SessionFactory;
import org.hibernate.cfg.Configuration;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.repository.support.JpaRepositoryFactory;
import org.testcontainers.junit.jupiter.Testcontainers;

import com.landy.admin.domain.entity.AdminAlimtalk;
import com.landy.admin.domain.entity.AdminAlimtalkOutbox;
import com.landy.admin.domain.entity.AdminFcmToken;
import com.landy.admin.domain.entity.AdminNotification;
import com.landy.admin.domain.entity.AdminNotificationOutbox;
import com.landy.admin.domain.type.AdminAlimtalkRecipientType;
import com.landy.admin.domain.type.AdminAlimtalkStatus;
import com.landy.admin.domain.type.AdminAlimtalkTrigger;
import com.landy.admin.domain.type.AdminAlimtalkType;
import com.landy.admin.domain.type.AdminNotificationDeliveryStatus;
import com.landy.admin.fixture.AdminPostgresFlywayTestFixture;
import com.landy.admin.fixture.AdminSharedPostgres;

/**
 * 관리자 알림·알림톡 매핑과 발송 쿼리를 Flyway로 만든 실제 PostgreSQL 스키마에서 실행한다.
 *
 * <p>사용자 경로·배치가 같은 행을 같은 조건으로 선점·종결하므로 쿼리 조건과 잠금이 실제 DB에서 의도대로 동작해야 한다. 행은
 * 사용자 경로 매핑을 쓰지 않고 SQL로 직접 만든다.
 */
@Testcontainers(disabledWithoutDocker = true)
class AdminNotifyPostgresTest {

    private static final AdminSharedPostgres.Database POSTGRES = AdminSharedPostgres.newDatabase();

    private static final LocalDateTime NOW = LocalDateTime.of(2026, 9, 29, 9, 0);
    private static final LocalDate SEPTEMBER = LocalDate.of(2026, 9, 1);

    private static SessionFactory factory;

    @BeforeAll
    static void preparePersistence() {
        AdminPostgresFlywayTestFixture.configure()
                .dataSource(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword())
                .locations("classpath:db/migration")
                .load()
                .migrate();
        factory = sessionFactory();
    }

    @AfterAll
    static void closeFactory() {
        if (factory != null) factory.close();
    }

    @BeforeEach
    void cleanRows() {
        factory.inTransaction(session -> {
            for (String table :
                    List.of("alimtalk_outbox", "alimtalks", "notification_outbox", "notifications", "fcm_tokens")) {
                session.createNativeMutationQuery("DELETE FROM " + table).executeUpdate();
            }
        });
    }

    @Test
    void alimtalkHistoryFiltersOnLatestActiveAttemptAndRetainsRowsWithoutAttempts() {
        long[] ids = new long[3];
        long[] latest = new long[1];
        factory.inTransaction(session -> {
            ids[0] = insertAlimtalk(session, 31L, 301L, null);
            ids[1] = insertAlimtalk(session, 31L, 302L, null);
            ids[2] = insertAlimtalk(session, 31L, 303L, NOW);
            insertAttempt(session, ids[0], AdminAlimtalkStatus.FAILED, null, NOW);
            latest[0] = insertAttempt(session, ids[0], AdminAlimtalkStatus.SENT, null, NOW);
            insertAttempt(session, ids[0], AdminAlimtalkStatus.UNKNOWN, NOW, NOW);
        });

        factory.inTransaction(session -> {
            var repository = new JpaRepositoryFactory(session).getRepository(AdminAlimtalkQueryRepository.class);
            var page = PageRequest.of(0, 20, Sort.by(Sort.Direction.DESC, "alimtalkId"));
            var all = repository.findAllWithLatestAttemptByFilter(31L, null, null, null, null, null, null, null, page);
            assertThat(all.getTotalElements()).isEqualTo(2);
            assertThat(((AdminAlimtalk) all.getContent().getFirst()[0]).getAlimtalkId())
                    .isEqualTo(ids[1]);
            assertThat(all.getContent().getFirst()[1]).isNull();

            var sent = repository.findAllWithLatestAttemptByFilter(
                    31L,
                    AdminAlimtalkRecipientType.TENANT,
                    301L,
                    AdminAlimtalkType.OVERDUE,
                    AdminAlimtalkTrigger.MANUAL,
                    AdminAlimtalkStatus.SENT,
                    SEPTEMBER,
                    SEPTEMBER,
                    page);
            assertThat(sent.getContent()).hasSize(1);
            assertThat(((AdminAlimtalk) sent.getContent().getFirst()[0]).getAlimtalkId())
                    .isEqualTo(ids[0]);
            assertThat(((AdminAlimtalkOutbox) sent.getContent().getFirst()[1]).getAlimtalkOutboxEventId())
                    .isEqualTo(latest[0]);
            assertThat(repository.findAllWithLatestAttemptByFilter(
                            31L, null, null, null, null, AdminAlimtalkStatus.FAILED, null, null, page))
                    .isEmpty();
            assertThat(repository.findAllWithLatestAttemptByFilter(
                            31L, AdminAlimtalkRecipientType.USER, 301L, null, null, null, null, null, page))
                    .isEmpty();
        });
    }

    @Test
    void manualResolutionOnlyClosesTheExpectedUnfinishedState() {
        long[] attempts = new long[2];
        factory.inTransaction(session -> {
            long alimtalkId = insertAlimtalk(session, 41L, 401L, null);
            attempts[0] = insertAttempt(session, alimtalkId, AdminAlimtalkStatus.READY, null, null);
            attempts[1] = insertAttempt(session, alimtalkId, AdminAlimtalkStatus.PENDING, null, NOW);
        });
        LocalDateTime resolvedAt = NOW.plusHours(1);

        factory.inTransaction(session -> {
            var repository = new JpaRepositoryFactory(session).getRepository(AdminAlimtalkOutboxRepository.class);
            // READY 종료는 READY에만, PENDING 종결은 PENDING에만 걸린다.
            assertThat(repository.finishPending(attempts[0], AdminAlimtalkStatus.SENT, "m-1", "MANUAL", resolvedAt))
                    .isZero();
            assertThat(repository.discardReady(attempts[1], "MANUAL", resolvedAt))
                    .isZero();
            assertThat(repository.discardReady(attempts[0], "MANUAL", resolvedAt))
                    .isEqualTo(1);
            assertThat(repository.finishPending(attempts[1], AdminAlimtalkStatus.SENT, "m-1", "MANUAL", resolvedAt))
                    .isEqualTo(1);
            // 이미 종결한 시도는 다시 바뀌지 않는다.
            assertThat(repository.discardReady(attempts[0], "MANUAL", resolvedAt.plusHours(1)))
                    .isZero();
            assertThat(repository.finishPending(
                            attempts[1], AdminAlimtalkStatus.FAILED, null, "MANUAL", resolvedAt.plusHours(1)))
                    .isZero();
        });

        factory.inSession(session -> {
            Map<String, Object> discarded = attemptRow(session, attempts[0]);
            assertThat(discarded)
                    .containsEntry("status", "FAILED")
                    .containsEntry("provider_code", "MANUAL")
                    .containsEntry("message_id", null)
                    .containsEntry("submitted_at", null)
                    .containsEntry("updated_at", resolvedAt);
            Map<String, Object> finished = attemptRow(session, attempts[1]);
            assertThat(finished)
                    .containsEntry("status", "SENT")
                    .containsEntry("provider_code", "MANUAL")
                    .containsEntry("message_id", "m-1")
                    .containsEntry("submitted_at", NOW)
                    .containsEntry("updated_at", resolvedAt);
        });
    }

    @Test
    void dispatchClaimSelectsEligibleRowsInCreationOrderAndHoldsRowLocks() throws SQLException {
        LocalDateTime retryBefore = NOW.minusMinutes(5);
        long[] ids = new long[7];
        factory.inTransaction(session -> {
            ids[0] = insertOutbox(session, "FAILED", 1, retryBefore, NOW.minusMinutes(1), null);
            ids[1] = insertOutbox(session, "PENDING", 0, null, NOW.minusMinutes(3), null);
            ids[2] = insertOutbox(session, "SENDING", 1, retryBefore.minusSeconds(1), NOW.minusMinutes(2), null);
            // 재시도 지연이 지나지 않았거나, 시도 횟수를 다 썼거나, 끝났거나, 삭제된 행은 집지 않는다.
            ids[3] = insertOutbox(session, "SENDING", 0, NOW, NOW.minusMinutes(4), null);
            ids[4] = insertOutbox(session, "FAILED", 2, retryBefore, NOW.minusMinutes(5), null);
            ids[5] = insertOutbox(session, "SENT", 1, retryBefore, NOW.minusMinutes(6), null);
            ids[6] = insertOutbox(session, "PENDING", 0, null, NOW.minusMinutes(7), NOW);
        });

        factory.inTransaction(session -> {
            var repository = new JpaRepositoryFactory(session).getRepository(AdminNotificationOutboxRepository.class);
            List<AdminNotificationOutbox> claimed =
                    repository.findAllReadyToDispatch(2, retryBefore, PageRequest.of(0, 10));

            assertThat(claimed)
                    .extracting(AdminNotificationOutbox::getNotificationOutboxEventId)
                    .containsExactly(ids[1], ids[2], ids[0]);
            // 선점 트랜잭션이 끝날 때까지 다른 발송기가 같은 행을 잠그지 못한다. 끝나면 다시 잠글 수 있다.
            assertThatThrownBy(() -> lockFromAnotherConnection(ids[1])).isInstanceOf(SQLException.class);
            assertThat(
                            repository
                                    .findAllByNotificationOutboxEventIdInAndDeletedAtIsNull(List.of(ids[3], ids[6]))
                                    .stream()
                                    .map(AdminNotificationOutbox::getStatus))
                    .containsExactly(AdminNotificationDeliveryStatus.SENDING);
        });
        lockFromAnotherConnection(ids[1]);
    }

    @Test
    void invalidTokenCleanupDeletesEveryRowWithTheRejectedValues() {
        factory.inTransaction(session -> {
            insertToken(session, 51L, "dead-token", null);
            insertToken(session, 52L, "deleted-dead-token", NOW);
            insertToken(session, 53L, "live-token", null);
        });

        factory.inTransaction(session -> {
            var repository = new JpaRepositoryFactory(session).getRepository(AdminFcmTokenRepository.class);
            assertThat(repository.deleteAllByValueIn(List.of("dead-token", "deleted-dead-token")))
                    .isEqualTo(2);
            assertThat(repository.existsByValueAndDeletedAtIsNull("live-token")).isTrue();
            assertThat(repository.findAllByUserIdAndDeletedAtIsNull(51L)).isEmpty();
        });
    }

    private long insertAlimtalk(Session session, long userId, long tenantId, LocalDateTime deletedAt) {
        return ((Number) session.createNativeQuery("""
                        INSERT INTO alimtalks (user_id, recipient_type, recipient_id, type, trigger_source,
                            billing_month, target_date, amount, created_at, updated_at, deleted_at)
                        VALUES (:userId, 'TENANT', :tenantId, 'OVERDUE', 'MANUAL', :month, :month, 100000,
                            :now, :now, :deletedAt)
                        RETURNING alimtalk_id
                        """, Long.class)
                        .setParameter("userId", userId)
                        .setParameter("tenantId", tenantId)
                        .setParameter("month", SEPTEMBER)
                        .setParameter("now", NOW)
                        .setParameter("deletedAt", deletedAt, LocalDateTime.class)
                        .getSingleResult())
                .longValue();
    }

    private long insertAttempt(
            Session session,
            long alimtalkId,
            AdminAlimtalkStatus status,
            LocalDateTime deletedAt,
            LocalDateTime submittedAt) {
        return ((Number) session.createNativeQuery("""
                        INSERT INTO alimtalk_outbox (alimtalk_id, status, submitted_at, created_at, updated_at, deleted_at)
                        VALUES (:alimtalkId, :status, :submittedAt, :now, :now, :deletedAt)
                        RETURNING alimtalk_outbox_event_id
                        """, Long.class)
                        .setParameter("alimtalkId", alimtalkId)
                        .setParameter("status", status.name())
                        .setParameter("submittedAt", submittedAt, LocalDateTime.class)
                        .setParameter("now", NOW)
                        .setParameter("deletedAt", deletedAt, LocalDateTime.class)
                        .getSingleResult())
                .longValue();
    }

    private long insertOutbox(
            Session session,
            String status,
            int attempts,
            LocalDateTime lastAttemptedAt,
            LocalDateTime createdAt,
            LocalDateTime deletedAt) {
        return ((Number) session.createNativeQuery("""
                        INSERT INTO notification_outbox (notification_id, user_id, fcm_token_id, token_value, status,
                            attempts, last_attempted_at, created_at, updated_at, deleted_at)
                        VALUES (1, 1, 1, 'token', :status, :attempts, :lastAttemptedAt, :createdAt, :createdAt,
                            :deletedAt)
                        RETURNING notification_outbox_event_id
                        """, Long.class)
                        .setParameter("status", status)
                        .setParameter("attempts", attempts)
                        .setParameter("lastAttemptedAt", lastAttemptedAt, LocalDateTime.class)
                        .setParameter("createdAt", createdAt)
                        .setParameter("deletedAt", deletedAt, LocalDateTime.class)
                        .getSingleResult())
                .longValue();
    }

    private void insertToken(Session session, long userId, String value, LocalDateTime deletedAt) {
        session.createNativeMutationQuery("""
                        INSERT INTO fcm_tokens (user_id, value, platform, silent_wakeup_subscribed, created_at, updated_at,
                            deleted_at)
                        VALUES (:userId, :value, 'ANDROID', FALSE, :now, :now, :deletedAt)
                        """)
                .setParameter("userId", userId)
                .setParameter("value", value)
                .setParameter("now", NOW)
                .setParameter("deletedAt", deletedAt, LocalDateTime.class)
                .executeUpdate();
    }

    private Map<String, Object> attemptRow(Session session, long attemptId) {
        Object[] row = session.createNativeQuery("""
                        SELECT status, provider_code, message_id, submitted_at, updated_at
                        FROM alimtalk_outbox WHERE alimtalk_outbox_event_id = :id
                        """, Object[].class)
                .setParameter("id", attemptId)
                .getSingleResult();
        Map<String, Object> values = new HashMap<>();
        values.put("status", row[0]);
        values.put("provider_code", row[1]);
        values.put("message_id", row[2]);
        values.put("submitted_at", localDateTime(row[3]));
        values.put("updated_at", localDateTime(row[4]));
        return values;
    }

    /** 드라이버·Hibernate 버전에 따라 native 조회의 TIMESTAMP가 Timestamp나 LocalDateTime으로 온다. */
    private static LocalDateTime localDateTime(Object value) {
        if (value instanceof Timestamp timestamp) {
            return timestamp.toLocalDateTime();
        }
        return (LocalDateTime) value;
    }

    /** 다른 발송기의 연결처럼 같은 행을 기다리지 않고 잠가 본다. 이미 잠겨 있으면 실패한다. */
    private static void lockFromAnotherConnection(long outboxId) throws SQLException {
        try (Connection connection = DriverManager.getConnection(
                        POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
                PreparedStatement statement = connection.prepareStatement(
                        "SELECT 1 FROM notification_outbox WHERE notification_outbox_event_id = ? FOR UPDATE NOWAIT")) {
            connection.setAutoCommit(false);
            statement.setLong(1, outboxId);
            statement.executeQuery().close();
            connection.rollback();
        }
    }

    private static SessionFactory sessionFactory() {
        return new Configuration()
                // 관리자 알림·알림톡 매핑을 Flyway 스키마와 hbm2ddl validate로 대조한다.
                .addAnnotatedClass(AdminNotification.class)
                .addAnnotatedClass(AdminNotificationOutbox.class)
                .addAnnotatedClass(AdminFcmToken.class)
                .addAnnotatedClass(AdminAlimtalk.class)
                .addAnnotatedClass(AdminAlimtalkOutbox.class)
                .setProperty("hibernate.connection.url", POSTGRES.getJdbcUrl())
                .setProperty("hibernate.connection.username", POSTGRES.getUsername())
                .setProperty("hibernate.connection.password", POSTGRES.getPassword())
                .setProperty("hibernate.hbm2ddl.auto", "validate")
                .setProperty("hibernate.jpa_callbacks.enabled", "false")
                .buildSessionFactory();
    }
}
