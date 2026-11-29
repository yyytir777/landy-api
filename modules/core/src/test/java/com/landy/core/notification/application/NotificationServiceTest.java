package com.landy.core.notification.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.verify;

import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.SliceImpl;
import org.springframework.data.domain.Sort;

import com.landy.core.fixture.NotificationFixture;
import com.landy.core.notification.domain.entity.Notification;
import com.landy.core.notification.implementation.PaymentNotificationAppender;
import com.landy.core.notification.implementation.inbox.NotificationReader;
import com.landy.core.notification.implementation.inbox.NotificationUpdater;
import com.landy.core.notification.implementation.send.NotificationOutboxDispatcher;
import com.landy.core.notification.infra.persistence.NotificationRepository;
import com.landy.usecases.global.application.query.PageQuery;
import com.landy.usecases.global.exception.BusinessException;
import com.landy.usecases.global.exception.ErrorCode;
import com.landy.usecases.notification.application.dto.NotificationListResponse;
import com.landy.usecases.notification.application.dto.ReadNotificationsCommand;

@ExtendWith(MockitoExtension.class)
class NotificationServiceTest {

    private static final Sort NOTIFICATION_SORT = Sort.by(Sort.Direction.DESC, "notificationId");

    @Mock
    private NotificationRepository notificationRepository;

    @Test
    void getNotificationsKeepsRequestedSizeBelowCapWithFixedSort() {
        Pageable expected = sortedNotificationPageable(2, 5);
        given(notificationRepository.findSliceByUserIdAndDeletedAtIsNull(1L, expected))
                .willReturn(new SliceImpl<>(List.of(), expected, false));

        notificationService().getNotifications(1L, new PageQuery(2, 5));

        verify(notificationRepository).findSliceByUserIdAndDeletedAtIsNull(1L, expected);
    }

    @Test
    void getNotificationsKeepsPageIndexAndFixedSortWhenCappingSize() {
        Pageable expected = sortedNotificationPageable(1, 100);
        given(notificationRepository.findSliceByUserIdAndDeletedAtIsNull(1L, expected))
                .willReturn(new SliceImpl<>(List.of(), expected, false));

        NotificationListResponse response = notificationService().getNotifications(1L, new PageQuery(1, 500));

        verify(notificationRepository).findSliceByUserIdAndDeletedAtIsNull(1L, expected);
        assertThat(response.page()).isEqualTo(2);
        assertThat(response.size()).isEqualTo(100);
        assertThat(response.hasNext()).isFalse();
    }

    @Test
    void getNotificationRejectsOtherUsersNotification() {
        Notification notification = notification(100L, 2L, false);
        given(notificationRepository.findByNotificationIdAndDeletedAtIsNull(100L))
                .willReturn(Optional.of(notification));

        assertThatThrownBy(() -> notificationService().getNotification(1L, 100L))
                .isInstanceOf(BusinessException.class)
                .extracting("errorCode")
                .isEqualTo(ErrorCode.NOTIFICATION_FORBIDDEN);
    }

    @Test
    void markNotificationAsReadMarksCurrentUsersNotification() {
        Notification notification = notification(100L, 1L, false);
        given(notificationRepository.findByNotificationIdAndDeletedAtIsNull(100L))
                .willReturn(Optional.of(notification));

        notificationService().markNotificationAsRead(1L, 100L);

        assertThat(notification.getIsRead()).isTrue();
    }

    @Test
    void markNotificationsAsReadMarksSelectedNotifications() {
        Notification first = notification(100L, 1L, false);
        Notification second = notification(90L, 1L, false);
        List<Long> notificationIds = List.of(100L, 90L);
        given(notificationRepository.findAllByNotificationIdInAndDeletedAtIsNull(notificationIds))
                .willReturn(List.of(first, second));

        notificationService().markNotificationsAsRead(1L, new ReadNotificationsCommand(notificationIds));

        assertThat(first.getIsRead()).isTrue();
        assertThat(second.getIsRead()).isTrue();
    }

    @Test
    void markNotificationsAsReadRejectsMissingNotification() {
        Notification first = notification(100L, 1L, false);
        List<Long> notificationIds = List.of(100L, 90L);
        given(notificationRepository.findAllByNotificationIdInAndDeletedAtIsNull(notificationIds))
                .willReturn(List.of(first));

        assertThatThrownBy(() -> notificationService()
                        .markNotificationsAsRead(1L, new ReadNotificationsCommand(notificationIds)))
                .isInstanceOf(BusinessException.class)
                .extracting("errorCode")
                .isEqualTo(ErrorCode.NOTIFICATION_NOT_FOUND);
        assertThat(first.getIsRead()).isFalse();
    }

    @Test
    void deleteNotificationMarksCurrentUsersNotificationDeleted() {
        Notification notification = notification(100L, 1L, false);
        given(notificationRepository.findByNotificationIdAndDeletedAtIsNull(100L))
                .willReturn(Optional.of(notification));

        notificationService().deleteNotification(1L, 100L);

        assertThat(notification.isDeleted()).isTrue();
    }

    @Test
    void markNotificationsAsReadRejectsOtherUsersNotificationAtomically() {
        Notification ownNotification = notification(100L, 1L, false);
        Notification othersNotification = notification(200L, 2L, false);
        List<Long> notificationIds = List.of(100L, 200L);
        given(notificationRepository.findAllByNotificationIdInAndDeletedAtIsNull(notificationIds))
                .willReturn(List.of(ownNotification, othersNotification));

        assertThatThrownBy(() -> notificationService()
                        .markNotificationsAsRead(1L, new ReadNotificationsCommand(notificationIds)))
                .isInstanceOf(BusinessException.class)
                .extracting("errorCode")
                .isEqualTo(ErrorCode.NOTIFICATION_FORBIDDEN);
        assertThat(ownNotification.getIsRead()).isFalse();
        assertThat(othersNotification.getIsRead()).isFalse();
    }

    private NotificationService notificationService() {
        return new NotificationService(
                new NotificationReader(notificationRepository),
                new NotificationUpdater(java.time.Clock.systemUTC()),
                org.mockito.Mockito.mock(PaymentNotificationAppender.class),
                org.mockito.Mockito.mock(NotificationOutboxDispatcher.class));
    }

    private Pageable sortedNotificationPageable(int page, int size) {
        return PageRequest.of(page, size, NOTIFICATION_SORT);
    }

    private Notification notification(Long notificationId, Long userId, boolean isRead) {
        return NotificationFixture.builder()
                .notificationId(notificationId)
                .userId(userId)
                .isRead(isRead)
                .build();
    }
}
