package com.landy.batch.notification.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Locale;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.aop.support.AopUtils;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.SpringBootConfiguration;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.persistence.autoconfigure.EntityScan;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.jpa.repository.config.EnableJpaAuditing;
import org.springframework.data.jpa.repository.config.EnableJpaRepositories;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.annotation.EnableTransactionManagement;
import org.testcontainers.junit.jupiter.Testcontainers;

import com.landy.batch.notification.implementation.policy.BillingNotificationPolicy;
import com.landy.batch.notification.implementation.send.NotificationOutboxAudit;
import com.landy.batch.rental.room.implementation.ActiveRoomNameReader;
import com.landy.core.fixture.PaymentFixture;
import com.landy.core.fixture.RoomFixture;
import com.landy.core.fixture.SharedPostgres;
import com.landy.core.fixture.TenantFixture;
import com.landy.core.fixture.UserFixture;
import com.landy.core.notification.domain.entity.Notification;
import com.landy.core.notification.domain.type.NotificationType;
import com.landy.core.notification.implementation.PaymentNotificationAppender;
import com.landy.core.notification.implementation.PaymentNotificationReader;
import com.landy.core.notification.implementation.PaymentRecordedNotificationRecorder;
import com.landy.core.notification.implementation.send.NotificationOutboxRecorder;
import com.landy.core.notification.implementation.send.NotificationOutboxWriter;
import com.landy.core.notification.infra.persistence.FcmTokenRepository;
import com.landy.core.notification.infra.persistence.NotificationOutboxEventRepository;
import com.landy.core.notification.infra.persistence.NotificationRepository;
import com.landy.core.rental.payment.domain.entity.Payment;
import com.landy.core.rental.payment.implementation.PaymentAllocationPolicy;
import com.landy.core.rental.payment.implementation.calculation.DefaultPaymentRuleEngine;
import com.landy.core.rental.payment.infra.persistence.PaymentRepository;
import com.landy.core.rental.room.domain.entity.Room;
import com.landy.core.rental.room.implementation.RoomNameResolver;
import com.landy.core.rental.room.infra.persistence.RoomRepository;
import com.landy.core.rental.tenant.domain.entity.Tenant;
import com.landy.core.rental.tenant.implementation.OldestOutstandingBillingCalculator;
import com.landy.core.rental.tenant.implementation.TenantBillingDataLoader;
import com.landy.core.rental.tenant.infra.persistence.TenantBillingPolicyRepository;
import com.landy.core.rental.tenant.infra.persistence.TenantRepository;
import com.landy.core.user.domain.entity.User;
import com.landy.core.user.domain.type.UserStatus;
import com.landy.core.user.infra.persistence.UserRepository;

@Testcontainers(disabledWithoutDocker = true)
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@org.springframework.test.context.ActiveProfiles("test")
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.NONE,
        classes = DailyNotificationFlywayPostgresIntegrationTest.MigrationTestConfiguration.class,
        properties = {
            "spring.config.import=classpath:landy-runtime.yml,classpath:landy-test.yml",
            "spring.flyway.enabled=true",
            "spring.jpa.hibernate.ddl-auto=none",
            "spring.datasource.hikari.maximum-pool-size=4"
        })
class DailyNotificationFlywayPostgresIntegrationTest {

    private static int createNotifications(DailyNotificationGenerator generator, Long userId, LocalDate date) {
        return generator.createPrepared(generator.prepareForUser(userId, date));
    }

    private static final LocalDate TODAY = LocalDate.of(2026, 7, 5);
    private static final LocalDate DUE_DATE = TODAY.minusDays(1);
    private static final long MONTHLY_CHARGE = 500_000L;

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
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private RoomRepository roomRepository;

    @Autowired
    private TenantRepository tenantRepository;

    @Autowired
    private TenantBillingPolicyRepository tenantBillingPolicyRepository;

    @Autowired
    private PaymentRepository paymentRepository;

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
        paymentRepository.deleteAll();
        tenantBillingPolicyRepository.deleteAll();
        tenantRepository.deleteAll();
        roomRepository.deleteAll();
        userRepository.deleteAll();
    }

    @Test
    void migratedDailyIndexAndWorkerPreserveOneNotificationPerTenantAndGenerationDate() {
        assertV37DailyUniqueIndexIsApplied();
        assertThat(AopUtils.isAopProxy(notificationGenerator)).isTrue();
        User user = saveUser();
        Tenant tenant = saveNotificationTarget(user);

        assertThat(createNotifications(notificationGenerator, user.getUserId(), TODAY))
                .isEqualTo(1);
        Notification firstNotification = getOnlyOverdueNotification();
        assertThat(firstNotification.getTenantId()).isEqualTo(tenant.getTenantId());
        assertThat(firstNotification.getTargetDate()).isEqualTo(DUE_DATE);
        assertThat(firstNotification.getDaysAfterDueDate()).isEqualTo(1);

        firstNotification.markDeleted(java.time.LocalDateTime.now());
        notificationRepository.saveAndFlush(firstNotification);

        assertThat(createNotifications(notificationGenerator, user.getUserId(), TODAY))
                .isZero();
        assertThat(findOverdueNotifications()).hasSize(1);

        Payment fullPayment = paymentRepository.saveAndFlush(PaymentFixture.builder()
                .userId(user.getUserId())
                .tenantId(tenant.getTenantId())
                .billingMonth(TODAY.withDayOfMonth(1))
                .paidAt(TODAY)
                .amount(MONTHLY_CHARGE)
                .build());

        assertThat(createNotifications(notificationGenerator, user.getUserId(), TODAY))
                .isZero();
        assertThat(createNotifications(notificationGenerator, user.getUserId(), TODAY.plusDays(1)))
                .isZero();

        fullPayment.markDeleted(java.time.LocalDateTime.now());
        paymentRepository.saveAndFlush(fullPayment);

        assertThat(createNotifications(notificationGenerator, user.getUserId(), TODAY.plusDays(1)))
                .isEqualTo(1);
        assertThat(findOverdueNotifications())
                .hasSize(2)
                .filteredOn(notification -> !notification.isDeleted())
                .singleElement()
                .satisfies(notification -> {
                    assertThat(notification.getTenantId()).isEqualTo(tenant.getTenantId());
                    assertThat(notification.getTargetDate()).isEqualTo(DUE_DATE);
                    assertThat(notification.getDaysAfterDueDate()).isEqualTo(2);
                });
    }

    @Test
    void contractStartHistorySurvivesDeletionAndAllowsADifferentStartDate() {
        User user = saveUser();
        user.updateNotification(false, false, false, true, null);
        userRepository.saveAndFlush(user);
        Room room = roomRepository.saveAndFlush(RoomFixture.builder()
                .userId(user.getUserId())
                .propertyId(user.getUserId())
                .name("269")
                .build());
        Tenant tenant = tenantRepository.saveAndFlush(TenantFixture.builder()
                .userId(user.getUserId())
                .propertyId(user.getUserId())
                .roomId(room.getRoomId())
                .startDate(TODAY.plusDays(3))
                .build());

        assertThat(createNotifications(notificationGenerator, user.getUserId(), TODAY))
                .isOne();
        Notification first = notificationRepository.findAll().getFirst();
        assertThat(first.getType()).isEqualTo(NotificationType.CONTRACT_STARTING);
        assertThat(first.getTargetDate()).isEqualTo(TODAY.plusDays(3));
        assertThat(first.getEffectiveDaysAfterDueDate()).isNull();
        first.markDeleted(TODAY.atTime(10, 0));
        notificationRepository.saveAndFlush(first);
        assertThat(createNotifications(notificationGenerator, user.getUserId(), TODAY))
                .isZero();

        Notification duplicate = Notification.builder()
                .userId(user.getUserId())
                .tenantId(tenant.getTenantId())
                .type(NotificationType.CONTRACT_STARTING)
                .targetDate(TODAY.plusDays(3))
                .title("입주 예정 알림")
                .content("중복 검증")
                .sentAt(TODAY.atTime(9, 0))
                .build();
        assertThatThrownBy(() -> notificationRepository.saveAndFlush(duplicate))
                .isInstanceOf(DataIntegrityViolationException.class);
        jdbcTemplate.update(
                "update tenants set start_date = ? where tenant_id = ?", TODAY.plusDays(6), tenant.getTenantId());
        assertThat(createNotifications(notificationGenerator, user.getUserId(), TODAY.plusDays(3)))
                .isOne();
        assertThat(notificationRepository.count()).isEqualTo(2);
        assertThat(jdbcTemplate.queryForObject("""
                select indisvalid and indisready from pg_index
                where indexrelid = 'ux_notifications_contract_starting_dedup'::regclass
                """, Boolean.class)).isTrue();
    }

    private void assertV37DailyUniqueIndexIsApplied() {
        assertThat(jdbcTemplate.queryForObject(
                        "select count(*) from flyway_schema_history where version = '37' and success", Integer.class))
                .isEqualTo(1);

        String indexDefinition = jdbcTemplate.queryForObject(
                "select indexdef from pg_indexes where schemaname = current_schema() and indexname = ?",
                String.class,
                "ux_notifications_overdue_daily");
        assertThat(indexDefinition.toLowerCase(Locale.ROOT))
                .contains("create unique index", "target_date", "coalesce(days_after_due_date, 1)", "where", "overdue");
    }

    private User saveUser() {
        return userRepository.saveAndFlush(UserFixture.builder()
                .email("flyway-daily-overdue@example.com")
                .phone("010-3000-0001")
                .userStatus(UserStatus.ONBOARDED)
                .notifyDue(false)
                .notifyOverdue(true)
                .build());
    }

    private Tenant saveNotificationTarget(User user) {
        Room room = roomRepository.saveAndFlush(RoomFixture.builder()
                .userId(user.getUserId())
                .propertyId(user.getUserId())
                .name("401")
                .build());
        return tenantRepository.saveAndFlush(TenantFixture.builder()
                .userId(user.getUserId())
                .propertyId(user.getUserId())
                .roomId(room.getRoomId())
                .name("Flyway 검증 임차인")
                .rentPrice(MONTHLY_CHARGE)
                .maintenanceFee(0L)
                .paymentDay(DUE_DATE.getDayOfMonth())
                .startDate(TODAY.withDayOfMonth(1))
                .notifyEnabled(true)
                .build());
    }

    private Notification getOnlyOverdueNotification() {
        List<Notification> notifications = findOverdueNotifications();
        assertThat(notifications).hasSize(1);
        return notifications.getFirst();
    }

    private List<Notification> findOverdueNotifications() {
        return notificationRepository.findAll().stream()
                .filter(notification -> notification.getType() == NotificationType.OVERDUE)
                .toList();
    }

    @SpringBootConfiguration
    @EnableAutoConfiguration
    @EnableTransactionManagement
    @EnableJpaAuditing
    @EnableJpaRepositories(basePackages = "com.landy")
    @EntityScan(basePackages = "com.landy")
    @Import({
        DailyNotificationGenerator.class,
        com.landy.batch.notification.implementation.DailyNotificationReader.class,
        com.landy.batch.notification.implementation.DailyNotificationAppender.class,
        PaymentNotificationReader.class,
        PaymentNotificationAppender.class,
        PaymentRecordedNotificationRecorder.class,
        NotificationOutboxWriter.class,
        NotificationOutboxRecorder.class,
        NotificationOutboxAudit.class,
        OldestOutstandingBillingCalculator.class,
        TenantBillingDataLoader.class,
        com.landy.core.rental.tenant.implementation.TenantBillingPolicyManager.class,
        DefaultPaymentRuleEngine.class,
        PaymentAllocationPolicy.class,
        BillingNotificationPolicy.class,
        RoomNameResolver.class,
        ActiveRoomNameReader.class
    })
    static class MigrationTestConfiguration {

        @Bean
        Clock clock() {
            return Clock.system(ZoneId.of("Asia/Seoul"));
        }
    }
}
