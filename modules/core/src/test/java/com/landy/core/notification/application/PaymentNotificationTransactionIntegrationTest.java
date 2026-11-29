package com.landy.core.notification.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import com.landy.core.fixture.FcmTokenFixture;
import com.landy.core.fixture.RoomFixture;
import com.landy.core.fixture.TenantFixture;
import com.landy.core.fixture.UserFixture;
import com.landy.core.notification.application.dto.PushSendResult;
import com.landy.core.notification.domain.type.NotificationDeliveryStatus;
import com.landy.core.notification.domain.type.NotificationType;
import com.landy.core.notification.implementation.PaymentNotificationAppender;
import com.landy.core.notification.implementation.PaymentNotificationReader;
import com.landy.core.notification.implementation.PaymentRecordedNotificationRecorder;
import com.landy.core.notification.implementation.send.NotificationOutboxDispatcher;
import com.landy.core.notification.implementation.send.NotificationOutboxRecorder;
import com.landy.core.notification.implementation.send.NotificationOutboxWriter;
import com.landy.core.notification.implementation.send.PushGateway;
import com.landy.core.notification.infra.persistence.FcmTokenRepository;
import com.landy.core.notification.infra.persistence.NotificationOutboxEventRepository;
import com.landy.core.notification.infra.persistence.NotificationRepository;
import com.landy.core.rental.payment.domain.event.PaymentRecordedEvent;
import com.landy.core.rental.payment.domain.type.PaymentSource;
import com.landy.core.rental.room.domain.entity.Room;
import com.landy.core.rental.room.implementation.RoomNameResolver;
import com.landy.core.rental.room.infra.persistence.RoomRepository;
import com.landy.core.rental.tenant.domain.entity.Tenant;
import com.landy.core.rental.tenant.infra.persistence.TenantRepository;
import com.landy.core.user.domain.entity.User;
import com.landy.core.user.domain.type.UserStatus;
import com.landy.core.user.infra.persistence.UserRepository;

/** 수동입금 알림의 inbox/outbox 원자성과 커밋 이후 외부 발송을 core의 실제 트랜잭션으로 검증한다. */
@SpringBootTest(
        classes = PaymentNotificationTransactionIntegrationTest.TestApplication.class,
        properties = {
            "spring.flyway.enabled=false",
            "spring.datasource.url=jdbc:h2:mem:payment-notification-tx;MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;NON_KEYWORDS=VALUE",
            "spring.jpa.hibernate.ddl-auto=create-drop",
            "notification.retry.max-attempts=2",
            "notification.retry.delay-minutes=5"
        })
class PaymentNotificationTransactionIntegrationTest {

    private static final LocalDate TODAY = LocalDate.of(2026, 7, 5);

    @Autowired
    private NotificationOutboxRecorder outboxRecorder;

    @Autowired
    private PaymentNotificationAppender paymentNotificationAppender;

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
    private JdbcTemplate jdbcTemplate;

    private Long failedUserId;
    private Long firstFailedUserTenantId;

    @BeforeEach
    void setUp() {
        notificationOutboxRepository.deleteAll();
        notificationRepository.deleteAll();
        fcmTokenRepository.deleteAll();
        tenantRepository.deleteAll();
        roomRepository.deleteAll();
        userRepository.deleteAll();

        User failedUser = saveUser("failed@example.com", "010-1000-0001");
        failedUserId = failedUser.getUserId();
        Room failedRoom1 = saveRoom(failedUserId, "101");
        firstFailedUserTenantId =
                saveTenant(failedUserId, failedRoom1.getRoomId(), "알림 대상 임차인").getTenantId();

        fcmTokenRepository.save(FcmTokenFixture.builder()
                .userId(failedUserId)
                .value("failed-user-token")
                .build());
    }

    @Test
    void paymentNotificationCommitsBeforeFcmAndSendsOutsideTransaction() {
        PushGateway gateway = mock(PushGateway.class);
        given(gateway.sendEach(any())).willAnswer(invocation -> {
            assertThat(TransactionSynchronizationManager.isActualTransactionActive())
                    .isFalse();
            assertThat(notificationRepository.findAll()).singleElement().satisfies(notification -> {
                assertThat(notification.getType()).isEqualTo(NotificationType.PAYMENT_RECORDED);
                assertThat(notification.getTenantId()).isEqualTo(firstFailedUserTenantId);
            });
            assertThat(notificationOutboxRepository.findAll()).singleElement().satisfies(outbox -> {
                assertThat(outbox.getStatus()).isEqualTo(NotificationDeliveryStatus.SENDING);
            });
            return List.of(PushSendResult.success("payment-message"));
        });

        paymentPushService(gateway).sendPaymentRecordedPush(paymentEvent());

        verify(gateway).sendEach(any());
        assertThat(notificationOutboxRepository.findAll()).singleElement().satisfies(outbox -> {
            assertThat(outbox.getStatus()).isEqualTo(NotificationDeliveryStatus.SENT);
        });
    }

    @Test
    void paymentNotificationWithoutTokensStillCommitsInboxWithoutFcm() {
        jdbcTemplate.update("delete from fcm_tokens where user_id = ?", failedUserId);
        PushGateway gateway = mock(PushGateway.class);

        paymentPushService(gateway).sendPaymentRecordedPush(paymentEvent());

        assertThat(notificationRepository.findAll()).singleElement().satisfies(notification -> {
            assertThat(notification.getUserId()).isEqualTo(failedUserId);
            assertThat(notification.getType()).isEqualTo(NotificationType.PAYMENT_RECORDED);
        });
        assertThat(notificationOutboxRepository.count()).isZero();
        verifyNoInteractions(gateway);
    }

    @Test
    void paymentOutboxFailureRollsBackInboxAndNeverCallsFcm() {
        doThrow(new IllegalStateException("payment outbox save failed"))
                .when(notificationOutboxRepository)
                .saveAll(any());
        PushGateway gateway = mock(PushGateway.class);

        assertThatThrownBy(() -> paymentPushService(gateway).sendPaymentRecordedPush(paymentEvent()))
                .isInstanceOf(DataAccessException.class)
                .hasRootCauseMessage("payment outbox save failed");

        assertThat(notificationRepository.count()).isZero();
        assertThat(notificationOutboxRepository.count()).isZero();
        verifyNoInteractions(gateway);
    }

    private PaymentRecordedEvent paymentEvent() {
        return new PaymentRecordedEvent(100L, failedUserId, firstFailedUserTenantId, PaymentSource.BANK_AUTO);
    }

    private NotificationService paymentPushService(PushGateway gateway) {
        return new NotificationService(
                org.mockito.Mockito.mock(com.landy.core.notification.implementation.inbox.NotificationReader.class),
                org.mockito.Mockito.mock(com.landy.core.notification.implementation.inbox.NotificationUpdater.class),
                paymentNotificationAppender,
                new NotificationOutboxDispatcher(outboxRecorder, gateway, Clock.system(ZoneId.of("Asia/Seoul"))));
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
    @Import({
        com.landy.core.support.CoreJpaTestConfiguration.class,
        PaymentNotificationReader.class,
        PaymentNotificationAppender.class,
        PaymentRecordedNotificationRecorder.class,
        NotificationOutboxWriter.class,
        NotificationOutboxRecorder.class,
        RoomNameResolver.class
    })
    static class TestApplication {}
}
