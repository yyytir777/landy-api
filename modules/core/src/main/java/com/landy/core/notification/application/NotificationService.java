package com.landy.core.notification.application;

import java.util.List;

import org.springframework.data.domain.Slice;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import lombok.RequiredArgsConstructor;

import com.landy.core.notification.domain.entity.Notification;
import com.landy.core.notification.domain.entity.NotificationOutboxEvent;
import com.landy.core.notification.implementation.NotificationResponseMapper;
import com.landy.core.notification.implementation.PaymentNotificationAppender;
import com.landy.core.notification.implementation.inbox.NotificationReader;
import com.landy.core.notification.implementation.inbox.NotificationUpdater;
import com.landy.core.notification.implementation.send.NotificationOutboxDispatcher;
import com.landy.core.rental.payment.domain.event.PaymentRecordedEvent;
import com.landy.usecases.global.application.query.PageQuery;
import com.landy.usecases.notification.application.NotificationUseCase;
import com.landy.usecases.notification.application.dto.NotificationListResponse;
import com.landy.usecases.notification.application.dto.NotificationResponse;
import com.landy.usecases.notification.application.dto.ReadNotificationsCommand;
import com.landy.usecases.notification.application.dto.UnreadNotificationCountResponse;

/**
 * 알림함 조회·읽음·삭제와 납부 결과 알림을 조립하며 각 진입점의 트랜잭션을 유지한다.
 * 월주차를 포함한 모든 계약 알림은 tenantId를 사용하고 기존 응답의 optional 필드는 유지한다.
 */
@Service
@RequiredArgsConstructor
public class NotificationService implements NotificationUseCase {

    private final NotificationReader notificationReader;
    private final NotificationUpdater notificationUpdater;
    private final PaymentNotificationAppender paymentNotificationAppender;
    private final NotificationOutboxDispatcher notificationOutboxDispatcher;

    @Transactional(readOnly = true)
    @Override
    public NotificationListResponse getNotifications(Long userId, PageQuery pageQuery) {
        Slice<Notification> notificationPage = notificationReader.readPage(userId, pageQuery);
        return NotificationResponseMapper.toNotificationListResponse(notificationPage);
    }

    @Transactional(readOnly = true)
    @Override
    public NotificationResponse getNotification(Long userId, Long notificationId) {
        Notification notification = notificationReader.requireOwned(userId, notificationId);
        return NotificationResponseMapper.toNotificationResponse(notification);
    }

    @Transactional(readOnly = true)
    @Override
    public UnreadNotificationCountResponse getUnreadNotificationCount(Long userId) {
        long unreadCount = notificationReader.countUnread(userId);
        return UnreadNotificationCountResponse.of(unreadCount);
    }

    @Transactional
    @Override
    public void markNotificationAsRead(Long userId, Long notificationId) {
        Notification notification = notificationReader.requireOwned(userId, notificationId);
        notificationUpdater.markRead(notification);
    }

    @Transactional
    @Override
    public void markNotificationsAsRead(Long userId, ReadNotificationsCommand command) {
        List<Notification> notifications = notificationReader.readSelection(userId, command);
        notificationUpdater.markRead(notifications);
    }

    @Transactional
    @Override
    public void deleteNotification(Long userId, Long notificationId) {
        Notification notification = notificationReader.requireOwned(userId, notificationId);
        notificationUpdater.delete(notification);
    }

    /** 자동 납부 알림 적재가 커밋된 뒤 푸시를 보내며 외부 발송을 감싸는 트랜잭션은 열지 않는다. */
    public void sendPaymentRecordedPush(PaymentRecordedEvent event) {
        List<NotificationOutboxEvent> outboxEvents = paymentNotificationAppender.append(event);
        notificationOutboxDispatcher.dispatchSpecific(outboxEvents);
    }
}
