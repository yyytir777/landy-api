package com.landy.batch.notification.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.persistence.autoconfigure.EntityScan;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataAccessException;
import org.springframework.data.jpa.repository.config.EnableJpaAuditing;
import org.springframework.data.jpa.repository.config.EnableJpaRepositories;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.transaction.annotation.EnableTransactionManagement;

import tools.jackson.databind.ObjectMapper;

import com.landy.batch.notification.application.dto.PreparedDailyNotificationUser;
import com.landy.batch.notification.application.send.NotificationDispatchService;
import com.landy.batch.notification.implementation.policy.BillingNotificationPolicy;
import com.landy.batch.notification.implementation.send.NotificationOutboxAudit;
import com.landy.batch.rental.room.implementation.ActiveRoomNameReader;
import com.landy.core.fixture.FcmTokenFixture;
import com.landy.core.fixture.NotificationOutboxEventFixture;
import com.landy.core.fixture.RoomFixture;
import com.landy.core.fixture.TenantFixture;
import com.landy.core.fixture.UserFixture;
import com.landy.core.notification.application.dto.DispatchResult;
import com.landy.core.notification.application.dto.DispatchSummary;
import com.landy.core.notification.application.dto.PushContent;
import com.landy.core.notification.application.dto.PushSendResult;
import com.landy.core.notification.domain.entity.Notification;
import com.landy.core.notification.domain.entity.NotificationOutboxEvent;
import com.landy.core.notification.domain.type.NotificationDeliveryStatus;
import com.landy.core.notification.implementation.send.NotificationOutboxDispatcher;
import com.landy.core.notification.implementation.send.NotificationOutboxRecorder;
import com.landy.core.notification.implementation.send.NotificationOutboxWriter;
import com.landy.core.notification.implementation.send.PushGateway;
import com.landy.core.notification.infra.persistence.FcmTokenRepository;
import com.landy.core.notification.infra.persistence.NotificationOutboxEventRepository;
import com.landy.core.notification.infra.persistence.NotificationRepository;
import com.landy.core.rental.payment.implementation.PaymentAllocationPolicy;
import com.landy.core.rental.payment.implementation.calculation.DefaultPaymentRuleEngine;
import com.landy.core.rental.room.domain.entity.Room;
import com.landy.core.rental.room.implementation.RoomNameResolver;
import com.landy.core.rental.room.infra.persistence.RoomRepository;
import com.landy.core.rental.tenant.domain.entity.Tenant;
import com.landy.core.rental.tenant.implementation.OldestOutstandingBillingCalculator;
import com.landy.core.rental.tenant.implementation.TenantBillingDataLoader;
import com.landy.core.rental.tenant.infra.persistence.TenantRepository;
import com.landy.core.user.domain.entity.User;
import com.landy.core.user.domain.type.UserStatus;
import com.landy.core.user.infra.persistence.UserRepository;

/** 일일 생성·재시도·감사 단계가 공용 core 저장소와 동일한 트랜잭션 계약으로 동작하는지 검증한다. */
@SpringBootTest(
        classes = DailyNotificationTransactionIntegrationTest.TestApplication.class,
        properties = {
            "spring.flyway.enabled=false",
            "spring.batch.job.enabled=false",
            "spring.batch.jdbc.initialize-schema=never",
            "spring.datasource.url=jdbc:h2:mem:daily-notification-tx;MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;NON_KEYWORDS=VALUE",
            "spring.jpa.hibernate.ddl-auto=create-drop",
            "notification.retry.max-attempts=2",
            "notification.retry.delay-minutes=5"
        })
class DailyNotificationTransactionIntegrationTest {

    private static int createNotifications(DailyNotificationGenerator generator, Long userId, LocalDate date) {
        return generator.createPrepared(generator.prepareForUser(userId, date));
    }

    private static final LocalDate TODAY = LocalDate.of(2026, 7, 5);

    @Autowired
    private DailyNotificationGenerator notificationGenerator;

    @Autowired
    private NotificationOutboxRecorder outboxRecorder;

    @Autowired
    private NotificationOutboxAudit outboxAudit;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private RoomRepository roomRepository;

    @Autowired
    private TenantRepository tenantRepository;

    @Autowired
    private FcmTokenRepository fcmTokenRepository;

    @MockitoSpyBean
    private NotificationRepository notificationRepository;

    @MockitoSpyBean
    private NotificationOutboxEventRepository notificationOutboxRepository;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    private Long failedUserId;
    private Long committedUserId;
    private Long missingRoomId;

    @BeforeEach
    void setUp() {
        notificationOutboxRepository.deleteAll();
        notificationRepository.deleteAll();
        fcmTokenRepository.deleteAll();
        tenantRepository.deleteAll();
        roomRepository.deleteAll();
        userRepository.deleteAll();

        User failedUser = saveUser("failed@example.com", "010-1000-0001");
        User committedUser = saveUser("committed@example.com", "010-1000-0002");
        failedUserId = failedUser.getUserId();
        committedUserId = committedUser.getUserId();

        Room failedRoom1 = saveRoom(failedUserId, "101");
        Room failedRoom2 = saveRoom(failedUserId, "102");
        Room committedRoom = saveRoom(committedUserId, "201");
        missingRoomId = failedRoom2.getRoomId();

        saveTenant(failedUserId, failedRoom1.getRoomId(), "실패 사용자 임차인 1");
        saveTenant(failedUserId, failedRoom2.getRoomId(), "실패 사용자 임차인 2");
        saveTenant(committedUserId, committedRoom.getRoomId(), "정상 사용자 임차인");

        fcmTokenRepository.save(FcmTokenFixture.builder()
                .userId(failedUserId)
                .value("failed-user-token")
                .build());
        fcmTokenRepository.save(FcmTokenFixture.builder()
                .userId(committedUserId)
                .value("committed-user-token")
                .build());
    }

    @Test
    void preparedNotificationsMayBeCreatedAfterWithdrawalButRemovedTokensDoNotProduceOutboxes() {
        PreparedDailyNotificationUser prepared = notificationGenerator.prepareForUser(committedUserId, TODAY);
        LocalDateTime withdrawnAt = TODAY.atTime(9, 0);
        jdbcTemplate.update("update users set deleted_at = ? where user_id = ?", withdrawnAt, committedUserId);
        jdbcTemplate.update("update tenants set deleted_at = ? where user_id = ?", withdrawnAt, committedUserId);
        jdbcTemplate.update("update notifications set deleted_at = ? where user_id = ?", withdrawnAt, committedUserId);
        jdbcTemplate.update(
                "update notification_outbox set deleted_at = ? where user_id = ?", withdrawnAt, committedUserId);
        jdbcTemplate.update("delete from fcm_tokens where user_id = ?", committedUserId);

        assertThat(notificationGenerator.createPrepared(prepared)).isEqualTo(1);
        assertThat(notificationRepository.findAll()).singleElement().satisfies(notification -> {
            assertThat(notification.getUserId()).isEqualTo(committedUserId);
            assertThat(notification.isDeleted()).isFalse();
        });
        assertThat(notificationOutboxRepository.count()).isZero();
        assertThat(notificationGenerator.prepareForUser(committedUserId, TODAY).decisionsByTenant())
                .isEmpty();
    }

    @Test
    void removingTokensAfterCreationSkipsTheOutboxWithoutCallingTheGateway() {
        assertThat(createNotifications(notificationGenerator, committedUserId, TODAY))
                .isEqualTo(1);
        jdbcTemplate.update("delete from fcm_tokens where user_id = ?", committedUserId);
        PushGateway gateway = mock(PushGateway.class);

        DispatchSummary result = dispatchServiceAt(gateway, TODAY.atTime(9, 0)).dispatchReadyUntilDrained(100);

        assertThat(result.result().skipped()).isEqualTo(1);
        verify(gateway, never()).sendEach(any());
        assertThat(notificationOutboxRepository.findAll()).singleElement().satisfies(outbox -> {
            assertThat(outbox.getStatus()).isEqualTo(NotificationDeliveryStatus.SKIPPED);
        });
    }

    @Test
    void missingRoomExcludesOnlyTheAffectedTenantAndPreservesOtherPreparedNotifications() {
        roomRepository.deleteById(missingRoomId);
        roomRepository.flush();
        Long validTenantId =
                tenantRepository.findAllByUserIdAndDeletedAtIsNullOrderByCreatedAtDesc(failedUserId).stream()
                        .filter(tenant -> !missingRoomId.equals(tenant.getRoomId()))
                        .map(Tenant::getTenantId)
                        .findFirst()
                        .orElseThrow();

        PreparedDailyNotificationUser partial = notificationGenerator.prepareForUser(failedUserId, TODAY);
        PreparedDailyNotificationUser complete = notificationGenerator.prepareForUser(committedUserId, TODAY);

        assertThat(partial.preparationFailed()).isTrue();
        assertThat(partial.decisionsByTenant()).containsOnlyKeys(validTenantId);
        assertThat(complete.preparationFailed()).isFalse();
        assertThat(notificationGenerator.createPrepared(partial) + notificationGenerator.createPrepared(complete))
                .isEqualTo(2);
        assertThat(notificationRepository.findAll())
                .extracting(Notification::getUserId)
                .containsExactlyInAnyOrder(failedUserId, committedUserId);
        assertThat(notificationOutboxRepository.findAll())
                .extracting(outbox -> outbox.getUserId())
                .containsExactlyInAnyOrder(failedUserId, committedUserId);
    }

    @Test
    void rollsBackTheFailedUsersNotificationAndOutboxTogether() {
        PreparedDailyNotificationUser committed = notificationGenerator.prepareForUser(committedUserId, TODAY);
        PreparedDailyNotificationUser failed = notificationGenerator.prepareForUser(failedUserId, TODAY);
        doThrow(new IllegalStateException("outbox save failed"))
                .when(notificationOutboxRepository)
                .saveAll(argThat(
                        outboxes -> outboxes.iterator().next().getUserId().equals(failedUserId)));

        assertThat(notificationGenerator.createPrepared(committed)).isEqualTo(1);
        assertThatThrownBy(() -> notificationGenerator.createPrepared(failed))
                .isInstanceOf(DataAccessException.class)
                .hasRootCauseMessage("outbox save failed");

        // 알림과 outbox는 사용자 한 명 안에서 함께 커밋되거나 함께 사라진다.
        assertThat(notificationRepository.findAll())
                .extracting(Notification::getUserId)
                .containsExactly(committedUserId);
        assertThat(notificationOutboxRepository.findAll())
                .extracting(NotificationOutboxEvent::getUserId)
                .containsExactly(committedUserId);
    }

    @Test
    void commitsTwoNotificationsAsOneAggregatedPushPerTokenAndReplaysIdempotently() throws Exception {
        fcmTokenRepository.save(FcmTokenFixture.builder()
                .userId(failedUserId)
                .value("failed-user-token-2")
                .build());

        int firstCreated = createNotifications(notificationGenerator, failedUserId, TODAY);
        int replayCreated = createNotifications(notificationGenerator, failedUserId, TODAY);

        List<Notification> notifications = notificationRepository.findAll().stream()
                .filter(notification -> failedUserId.equals(notification.getUserId()))
                .toList();
        List<NotificationOutboxEvent> outboxes = notificationOutboxRepository.findAll().stream()
                .filter(outbox -> failedUserId.equals(outbox.getUserId()))
                .toList();
        Long representativeNotificationId = notifications.stream()
                .map(Notification::getNotificationId)
                .max(Long::compareTo)
                .orElseThrow();

        assertThat(firstCreated).isEqualTo(2);
        assertThat(replayCreated).isZero();
        assertThat(notifications).hasSize(2);
        assertThat(outboxes).hasSize(2);
        assertThat(outboxes)
                .extracting(NotificationOutboxEvent::getNotificationId)
                .containsOnly(representativeNotificationId);
        assertThat(outboxes).extracting(NotificationOutboxEvent::getFcmTokenId).doesNotHaveDuplicates();
        assertThat(outboxes)
                .extracting(NotificationOutboxEvent::getPayloadJson)
                .doesNotContainNull()
                .containsOnly(outboxes.getFirst().getPayloadJson());

        PushContent payload = objectMapper.readValue(outboxes.getFirst().getPayloadJson(), PushContent.class);
        assertThat(payload.title()).isEqualTo("새 알림이 2건 있어요");
        assertThat(payload.body()).isEqualTo("납부일 2건을 확인해 주세요.");
        assertThat(payload.data())
                .containsEntry("notificationId", representativeNotificationId.toString())
                .containsEntry("aggregated", "true")
                .containsEntry("notificationCount", "2");
    }

    @Test
    void keepsFailedOutboxPendingUntilItsRetryDelayPassesAndThenSendsIt() {
        createNotifications(notificationGenerator, committedUserId, TODAY);
        PushGateway gateway = mock(PushGateway.class);
        given(gateway.sendEach(any()))
                .willReturn(
                        List.of(PushSendResult.retryableFailure("INTERNAL", "temporary failure")),
                        List.of(PushSendResult.success("message-1")));

        DispatchSummary failed =
                dispatchServiceAt(gateway, TODAY.atTime(9, 0, 5)).dispatchReadyUntilDrained(100);
        assertThat(failed.processedCount()).isEqualTo(1);
        assertThat(failed.result().failed()).isEqualTo(1);

        DispatchSummary waiting = dispatchServiceAt(gateway, TODAY.atTime(9, 5)).dispatchReadyUntilDrained(100);
        assertThat(waiting.processedCount()).isZero();
        assertThat(waiting.result()).isEqualTo(DispatchResult.empty());
        verify(gateway, times(1)).sendEach(any());

        DispatchSummary recovered =
                dispatchServiceAt(gateway, TODAY.atTime(9, 10)).dispatchReadyUntilDrained(100);
        assertThat(recovered.processedCount()).isEqualTo(1);
        assertThat(recovered.result().sent()).isEqualTo(1);
        verify(gateway, times(2)).sendEach(any());
        assertThat(notificationOutboxRepository.findAll()).singleElement().satisfies(outbox -> {
            assertThat(outbox.getStatus()).isEqualTo(NotificationDeliveryStatus.SENT);
            assertThat(outbox.getAttempts()).isEqualTo(2);
        });
    }

    @Test
    void unresolvedCountIncludesExhaustedRowsButExcludesTerminalAndFreshOnes() {
        LocalDateTime now = TODAY.atTime(9, 0, 5);
        List<NotificationOutboxEvent> outboxes = new ArrayList<>();
        for (long index = 0; index < 7; index++) {
            outboxes.add(NotificationOutboxEventFixture.builder()
                    .notificationId(index + 100)
                    .userId(index % 2 == 0 ? failedUserId : committedUserId)
                    .build());
        }
        outboxes.get(1).markSending(now);
        outboxes.get(2).markFailed(now, "retry later");
        for (int attempt = 0; attempt < 7; attempt++) {
            outboxes.get(3).markFailed(now, "retry exhausted");
        }
        outboxes.get(4).markSent(now);
        outboxes.get(5).markSkipped(now, "inactive token");
        outboxes.get(6).markDeleted(now);
        notificationOutboxRepository.saveAllAndFlush(outboxes);

        LocalDateTime lastUpdatedAt = notificationOutboxRepository.findAll().stream()
                .map(NotificationOutboxEvent::getUpdatedAt)
                .max(LocalDateTime::compareTo)
                .orElseThrow();

        // PENDING·SENDING·FAILED는 재시도 한도와 무관하게 모두 잡는다. 발송 창이 닫힌 뒤에는
        // 기회가 남았든 소진했든 똑같이 사람이 봐야 하는 건이다. SENT·SKIPPED·삭제는 끝난 것이다.
        assertThat(outboxAudit.countUnresolvedBefore(lastUpdatedAt.plusSeconds(1)))
                .isEqualTo(4);
        // 방금 생겨 아직 발송 중인 행은 잔여로 세지 않는다.
        assertThat(outboxAudit.countUnresolvedBefore(lastUpdatedAt.minusMinutes(1)))
                .isZero();
    }

    private NotificationDispatchService dispatchServiceAt(PushGateway gateway, LocalDateTime now) {
        ZoneId zone = ZoneId.of("Asia/Seoul");
        return new NotificationDispatchService(new NotificationOutboxDispatcher(
                outboxRecorder, gateway, Clock.fixed(now.atZone(zone).toInstant(), zone)));
    }

    private User saveUser(String email, String phone) {
        return userRepository.save(UserFixture.builder()
                .email(email)
                .phone(phone)
                .userStatus(UserStatus.ONBOARDED)
                .notifyDue(true)
                .notifyOverdue(false)
                .build());
    }

    private Room saveRoom(Long userId, String name) {
        return roomRepository.save(RoomFixture.builder()
                .userId(userId)
                .propertyId(userId)
                .name(name)
                .build());
    }

    private Tenant saveTenant(Long userId, Long roomId, String name) {
        return tenantRepository.save(TenantFixture.builder()
                .userId(userId)
                .propertyId(userId)
                .roomId(roomId)
                .name(name)
                .paymentDay(TODAY.getDayOfMonth())
                .startDate(TODAY.minusMonths(1))
                .notifyEnabled(true)
                .build());
    }

    @org.springframework.context.annotation.Configuration(proxyBeanMethods = false)
    @EnableAutoConfiguration
    @EnableTransactionManagement
    @EnableJpaAuditing
    @EnableJpaRepositories(basePackages = "com.landy")
    @EntityScan(basePackages = "com.landy")
    @Import({
        DailyNotificationGenerator.class,
        com.landy.batch.notification.implementation.DailyNotificationReader.class,
        com.landy.batch.notification.implementation.DailyNotificationAppender.class,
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
    static class TestApplication {

        @Bean
        ObjectMapper objectMapper() {
            return tools.jackson.databind.json.JsonMapper.builder().build();
        }

        @Bean
        Clock clock() {
            return Clock.system(ZoneId.of("Asia/Seoul"));
        }
    }
}
