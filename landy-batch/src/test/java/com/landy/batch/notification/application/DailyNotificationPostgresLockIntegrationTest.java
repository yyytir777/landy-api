package com.landy.batch.notification.application;

import static org.assertj.core.api.Assertions.assertThat;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.time.LocalDate;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import javax.sql.DataSource;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.junit.jupiter.Testcontainers;

import com.landy.batch.notification.application.dto.PreparedDailyNotificationUser;
import com.landy.core.fixture.FcmTokenFixture;
import com.landy.core.fixture.RoomFixture;
import com.landy.core.fixture.SharedPostgres;
import com.landy.core.fixture.TenantFixture;
import com.landy.core.fixture.UserFixture;
import com.landy.core.notification.domain.entity.Notification;
import com.landy.core.notification.infra.persistence.FcmTokenRepository;
import com.landy.core.notification.infra.persistence.NotificationOutboxEventRepository;
import com.landy.core.notification.infra.persistence.NotificationRepository;
import com.landy.core.rental.room.domain.entity.Room;
import com.landy.core.rental.room.infra.persistence.RoomRepository;
import com.landy.core.rental.tenant.domain.entity.Tenant;
import com.landy.core.rental.tenant.infra.persistence.TenantRepository;
import com.landy.core.user.domain.entity.User;
import com.landy.core.user.domain.type.UserStatus;
import com.landy.core.user.infra.persistence.UserRepository;

@Testcontainers(disabledWithoutDocker = true)
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@SpringBootTest(
        classes = DailyNotificationTransactionIntegrationTest.TestApplication.class,
        properties = {
            "spring.flyway.enabled=false",
            "spring.batch.job.enabled=false",
            "spring.batch.jdbc.initialize-schema=never",
            "spring.jpa.hibernate.ddl-auto=create-drop",
            "spring.datasource.hikari.maximum-pool-size=6"
        })
class DailyNotificationPostgresLockIntegrationTest {

    private static final LocalDate TODAY = LocalDate.of(2026, 7, 5);

    private static final SharedPostgres.Database POSTGRES = SharedPostgres.newDatabase();

    @DynamicPropertySource
    static void registerPostgresProperties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
        registry.add("spring.datasource.driver-class-name", () -> "org.postgresql.Driver");
    }

    @Autowired
    private DailyNotificationGenerator notificationGenerator;

    @Autowired
    private DataSource dataSource;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private RoomRepository roomRepository;

    @Autowired
    private TenantRepository tenantRepository;

    @Autowired
    private FcmTokenRepository fcmTokenRepository;

    @Autowired
    private NotificationRepository notificationRepository;

    @Autowired
    private NotificationOutboxEventRepository notificationOutboxRepository;

    @BeforeEach
    void cleanDatabase() {
        notificationOutboxRepository.deleteAll();
        notificationRepository.deleteAll();
        fcmTokenRepository.deleteAll();
        tenantRepository.deleteAll();
        roomRepository.deleteAll();
        userRepository.deleteAll();
    }

    @Test
    void preparesAndCreatesNotificationsWhileAnotherTransactionHoldsTheUserRowLock() throws Exception {
        User lockedUser = saveUser("locked@example.com", "010-2000-0001");
        saveNotificationTarget(lockedUser, "101", "잠긴 사용자 임차인");

        try (Connection lockHolder = dataSource.getConnection()) {
            lockHolder.setAutoCommit(false);
            lockUser(lockHolder, lockedUser.getUserId());
            ExecutorService executor = Executors.newSingleThreadExecutor();
            try {
                Future<Integer> result = executor.submit(() -> notificationGenerator.createPrepared(
                        notificationGenerator.prepareForUser(lockedUser.getUserId(), TODAY)));

                // 사용자 행 잠금이 유지되는 동안 두 서비스 트랜잭션 모두 완료해야 한다.
                assertThat(result.get(5, TimeUnit.SECONDS)).isEqualTo(1);
                assertThat(notificationRepository.findAll())
                        .extracting(Notification::getUserId)
                        .containsExactly(lockedUser.getUserId());
                assertThat(notificationOutboxRepository.findAll())
                        .extracting(outbox -> outbox.getUserId())
                        .containsExactly(lockedUser.getUserId());
            } finally {
                lockHolder.rollback();
                executor.shutdownNow();
            }
        }
    }

    @Test
    void preparingAgainExcludesCommittedNotificationsAndDoesNotDuplicateAggregatedOutboxes() {
        User user = saveUser("concurrent@example.com", "010-2000-0003");
        saveNotificationTarget(user, "301", "동시 실행 임차인");
        saveTenantTarget(user, "302", "동시 실행 임차인 2");
        fcmTokenRepository.save(FcmTokenFixture.builder()
                .userId(user.getUserId())
                .value("concurrent-token-2")
                .build());

        PreparedDailyNotificationUser prepared = notificationGenerator.prepareForUser(user.getUserId(), TODAY);
        assertThat(notificationGenerator.createPrepared(prepared)).isEqualTo(2);
        PreparedDailyNotificationUser replay = notificationGenerator.prepareForUser(user.getUserId(), TODAY);
        assertThat(replay.decisionsByTenant()).isEmpty();
        assertThat(notificationGenerator.createPrepared(replay)).isZero();

        List<Notification> notifications = notificationRepository.findAll();
        assertThat(notifications).hasSize(2).extracting(Notification::getUserId).containsOnly(user.getUserId());
        Long representativeNotificationId = notifications.stream()
                .map(Notification::getNotificationId)
                .max(Long::compareTo)
                .orElseThrow();
        assertThat(notificationOutboxRepository.findAll())
                .satisfiesExactlyInAnyOrder(
                        outbox -> {
                            assertThat(outbox.getUserId()).isEqualTo(user.getUserId());
                            assertThat(outbox.getNotificationId()).isEqualTo(representativeNotificationId);
                            assertThat(outbox.getPayloadJson()).contains("\"notificationCount\":\"2\"");
                        },
                        outbox -> {
                            assertThat(outbox.getUserId()).isEqualTo(user.getUserId());
                            assertThat(outbox.getNotificationId()).isEqualTo(representativeNotificationId);
                            assertThat(outbox.getPayloadJson()).contains("\"notificationCount\":\"2\"");
                        });
    }

    private void lockUser(Connection connection, Long userId) throws Exception {
        try (PreparedStatement statement =
                connection.prepareStatement("select user_id from users where user_id = ? for update")) {
            statement.setLong(1, userId);
            assertThat(statement.executeQuery().next()).isTrue();
        }
    }

    private User saveUser(String email, String phone) {
        return userRepository.save(UserFixture.builder()
                .email(email)
                .phone(phone)
                .userStatus(UserStatus.ONBOARDED)
                .notifyDue(false)
                .notifyOverdue(true)
                .build());
    }

    private void saveNotificationTarget(User user, String roomName, String tenantName) {
        saveTenantTarget(user, roomName, tenantName);
        fcmTokenRepository.save(FcmTokenFixture.builder()
                .userId(user.getUserId())
                .value("token-" + user.getUserId())
                .build());
    }

    private void saveTenantTarget(User user, String roomName, String tenantName) {
        Room room = roomRepository.save(RoomFixture.builder()
                .userId(user.getUserId())
                .propertyId(user.getUserId())
                .name(roomName)
                .build());
        Tenant tenant = tenantRepository.save(TenantFixture.builder()
                .userId(user.getUserId())
                .propertyId(user.getUserId())
                .roomId(room.getRoomId())
                .name(tenantName)
                .paymentDay(TODAY.minusDays(1).getDayOfMonth())
                .startDate(TODAY.minusMonths(1))
                .notifyEnabled(true)
                .build());
        assertThat(tenant.getTenantId()).isNotNull();
    }
}
