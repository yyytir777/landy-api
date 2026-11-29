package com.landy.core.notification.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.List;

import org.junit.jupiter.api.Test;
import org.mockito.InOrder;
import org.springframework.aop.framework.ProxyFactory;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.AnnotationTransactionAttributeSource;
import org.springframework.transaction.interceptor.TransactionInterceptor;
import org.springframework.transaction.support.AbstractPlatformTransactionManager;
import org.springframework.transaction.support.DefaultTransactionStatus;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import com.landy.core.notification.domain.entity.Notification;
import com.landy.core.notification.implementation.PaymentNotificationAppender;
import com.landy.core.notification.implementation.inbox.NotificationReader;
import com.landy.core.notification.implementation.inbox.NotificationUpdater;
import com.landy.core.notification.implementation.send.NotificationOutboxDispatcher;
import com.landy.usecases.notification.application.dto.ReadNotificationsCommand;

class NotificationServiceTransactionBoundaryTest {

    private final NotificationReader notificationReader = mock(NotificationReader.class);
    private final NotificationUpdater notificationUpdater = mock(NotificationUpdater.class);
    private final PaymentNotificationAppender paymentNotificationAppender = mock(PaymentNotificationAppender.class);
    private final NotificationOutboxDispatcher notificationOutboxDispatcher = mock(NotificationOutboxDispatcher.class);

    @Test
    void selectedReadCommandReachesOwnershipReaderIntactWithinWriteTransaction() {
        ReadNotificationsCommand command = new ReadNotificationsCommand(null);
        List<Notification> unreadNotifications = List.of();
        when(notificationReader.readSelection(1L, command)).thenAnswer(invocation -> {
            assertWriteTransaction();
            return unreadNotifications;
        });
        doAnswer(invocation -> {
                    assertWriteTransaction();
                    return null;
                })
                .when(notificationUpdater)
                .markRead(unreadNotifications);

        notificationService().markNotificationsAsRead(1L, command);

        InOrder notificationUpdateOrder = inOrder(notificationReader, notificationUpdater);
        notificationUpdateOrder.verify(notificationReader).readSelection(1L, command);
        notificationUpdateOrder.verify(notificationUpdater).markRead(unreadNotifications);
    }

    private NotificationService notificationService() {
        ProxyFactory proxyFactory = new ProxyFactory(new NotificationService(
                notificationReader, notificationUpdater, paymentNotificationAppender, notificationOutboxDispatcher));
        proxyFactory.setProxyTargetClass(true);
        proxyFactory.addAdvice(
                new TransactionInterceptor(new TestTransactionManager(), new AnnotationTransactionAttributeSource()));
        return (NotificationService) proxyFactory.getProxy();
    }

    private static void assertWriteTransaction() {
        assertThat(TransactionSynchronizationManager.isActualTransactionActive())
                .isTrue();
        assertThat(TransactionSynchronizationManager.isCurrentTransactionReadOnly())
                .isFalse();
    }

    private static final class TestTransactionManager extends AbstractPlatformTransactionManager {

        @Override
        protected Object doGetTransaction() {
            return new Object();
        }

        @Override
        protected void doBegin(Object transaction, TransactionDefinition definition) {}

        @Override
        protected void doCommit(DefaultTransactionStatus status) {}

        @Override
        protected void doRollback(DefaultTransactionStatus status) {}
    }
}
