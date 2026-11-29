package com.landy.core.notification.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.BDDMockito.willReturn;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.annotation.Transactional;

import com.landy.core.fixture.CoreIntegrationTestApplication;
import com.landy.core.notification.domain.entity.Notification;
import com.landy.core.notification.domain.type.NotificationType;
import com.landy.core.notification.infra.persistence.NotificationRepository;
import com.landy.core.user.domain.entity.User;
import com.landy.core.user.domain.type.OAuthProvider;
import com.landy.core.user.domain.type.UserStatus;
import com.landy.core.user.infra.persistence.UserRepository;
import com.landy.usecases.global.application.query.PageQuery;
import com.landy.usecases.notification.application.NotificationUseCase;
import com.landy.usecases.notification.application.dto.NotificationListResponse;
import com.landy.usecases.notification.application.dto.NotificationResponse;
import com.landy.usecases.notification.application.dto.ReadNotificationsCommand;

@SpringBootTest(
        classes = CoreIntegrationTestApplication.class,
        webEnvironment = SpringBootTest.WebEnvironment.NONE,
        properties = "spring.config.import=classpath:landy-runtime.yml,classpath:landy-test.yml")
@ActiveProfiles({"test", "core-integration-test"})
@Transactional
class NotificationInboxPersistenceIntegrationTest {

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private NotificationRepository notificationRepository;

    @Autowired
    private NotificationUseCase notificationUseCase;

    @MockitoBean
    private Clock clock;

    private Long userId;
    private Long legacyNotificationId;
    private Long legacyCustomNotificationId;

    @BeforeEach
    void setUp() {
        willReturn(Instant.parse("2026-09-04T03:00:00Z")).given(clock).instant();
        willReturn(ZoneId.of("Asia/Seoul")).given(clock).getZone();
        User user = userRepository.save(User.builder()
                .email(UUID.randomUUID() + "@example.com")
                .provider(OAuthProvider.GOOGLE)
                .userStatus(UserStatus.VERIFIED)
                .build());
        userId = user.getUserId();
        legacyNotificationId =
                notificationRepository.save(notification(user.getUserId(), 10L)).getNotificationId();
        legacyCustomNotificationId = notificationRepository
                .save(Notification.builder()
                        .userId(user.getUserId())
                        .title("기존 커스텀 알림")
                        .content("내용")
                        .type(NotificationType.CUSTOM)
                        .targetDate(LocalDate.of(2026, 9, 5))
                        .sentAt(LocalDateTime.of(2026, 9, 4, 12, 0))
                        .build())
                .getNotificationId();
    }

    @Test
    void listAndUnreadCountIncludeTenantAndCustomNotifications() {
        NotificationListResponse notifications = notificationUseCase.getNotifications(userId, new PageQuery(0, 20));
        assertThat(notifications.items())
                .extracting(NotificationResponse::notificationId)
                .containsExactly(legacyCustomNotificationId, legacyNotificationId);
        assertThat(notifications.items().getFirst().tenantId()).isNull();
        assertThat(notifications.items().get(1).tenantId()).isEqualTo(10L);
        assertThat(notificationUseCase.getUnreadNotificationCount(userId).unreadCount())
                .isEqualTo(2);
    }

    @Test
    void markAllReadCoversEveryNotificationKind() {
        notificationUseCase.markNotificationsAsRead(userId, ReadNotificationsCommand.all());
        assertThat(notificationRepository
                        .findById(legacyNotificationId)
                        .orElseThrow()
                        .getIsRead())
                .isTrue();
        assertThat(notificationRepository
                        .findById(legacyCustomNotificationId)
                        .orElseThrow()
                        .getIsRead())
                .isTrue();
    }

    private Notification notification(Long userId, Long tenantId) {
        return Notification.builder()
                .userId(userId)
                .tenantId(tenantId)
                .title("알림")
                .content("내용")
                .type(NotificationType.DUE)
                .targetDate(LocalDate.of(2026, 9, 5))
                .daysAfterDueDate(0)
                .sentAt(LocalDateTime.of(2026, 9, 4, 12, 0))
                .build();
    }
}
