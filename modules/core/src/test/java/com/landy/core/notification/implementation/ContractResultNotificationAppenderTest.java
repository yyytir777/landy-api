package com.landy.core.notification.implementation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Captor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.aop.framework.ProxyFactory;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.IllegalTransactionStateException;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.AnnotationTransactionAttributeSource;
import org.springframework.transaction.interceptor.TransactionInterceptor;
import org.springframework.transaction.support.AbstractPlatformTransactionManager;
import org.springframework.transaction.support.DefaultTransactionStatus;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

import tools.jackson.databind.json.JsonMapper;

import com.landy.core.fixture.FcmTokenFixture;
import com.landy.core.fixture.NotificationFixture;
import com.landy.core.notification.application.dto.PushContent;
import com.landy.core.notification.domain.entity.Notification;
import com.landy.core.notification.domain.entity.NotificationOutboxEvent;
import com.landy.core.notification.domain.type.NotificationType;
import com.landy.core.notification.implementation.inbox.NotificationAppender;
import com.landy.core.notification.implementation.send.NotificationOutboxWriter;
import com.landy.core.notification.infra.persistence.FcmTokenRepository;
import com.landy.core.notification.infra.persistence.NotificationOutboxEventRepository;
import com.landy.core.notification.infra.persistence.NotificationRepository;

@ExtendWith(MockitoExtension.class)
class ContractResultNotificationAppenderTest {

    private static final Clock CLOCK = Clock.fixed(Instant.parse("2026-08-15T01:00:00Z"), ZoneOffset.UTC);

    private final JsonMapper mapper = JsonMapper.builder().build();
    private final TestTransactionManager transactionManager = new TestTransactionManager();

    @Mock
    private FcmTokenRepository fcmTokenRepository;

    @Mock
    private NotificationRepository notificationRepository;

    @Mock
    private NotificationOutboxEventRepository outboxRepository;

    @Captor
    private ArgumentCaptor<List<NotificationOutboxEvent>> outboxesCaptor;

    @Test
    void createsNotificationAndTokenOutboxesWithExistingMobilePayloadInsideDecisionTransaction() throws Exception {
        Notification notification = NotificationFixture.builder()
                .notificationId(77L)
                .userId(7L)
                .tenantId(42L)
                .title("세입자 등록 완료")
                .content("계약서의 세입자 등록이 완료됐어요. 앱에서 확인해 보세요.")
                .type(NotificationType.CONTRACT_REGISTERED)
                .build();
        given(notificationRepository.save(any(Notification.class))).willAnswer(invocation -> {
            assertThat(TransactionSynchronizationManager.isActualTransactionActive())
                    .isTrue();
            return notification;
        });
        given(fcmTokenRepository.findAllByUserIdAndDeletedAtIsNull(7L))
                .willReturn(List.of(FcmTokenFixture.builder()
                        .fcmTokenId(9L)
                        .userId(7L)
                        .value("token-1")
                        .build()));
        ContractResultNotificationAppender appender = transactionalAppender();

        new TransactionTemplate(transactionManager)
                .executeWithoutResult(status -> appender.append(7L, "job-1", 1, 0, 42L, "document-1"));

        verify(outboxRepository).saveAll(outboxesCaptor.capture());
        NotificationOutboxEvent outbox = outboxesCaptor.getValue().getFirst();
        assertThat(outbox.getNotificationId()).isEqualTo(77L);
        assertThat(outbox.getFcmTokenId()).isEqualTo(9L);
        PushContent payload = mapper.readValue(outbox.getPayloadJson(), PushContent.class);
        assertThat(payload.data())
                .containsEntry("type", "CONTRACT_REGISTERED")
                .containsEntry("notificationId", "77")
                .containsEntry("jobId", "job-1")
                .containsEntry("registeredCount", "1")
                .containsEntry("failedCount", "0")
                .containsEntry("tenantId", "42")
                .containsEntry("documentId", "document-1");
        assertThat(transactionManager.commitCount).isEqualTo(1);
    }

    @Test
    void requiresTheExistingDecisionTransactionThroughTheSpringProxy() {
        ContractResultNotificationAppender appender = transactionalAppender();

        assertThatThrownBy(() -> appender.append(1L, "job", 1, 0, 2L, "document"))
                .isInstanceOf(IllegalTransactionStateException.class);
        assertThatThrownBy(() -> appender.appendRejection(1L, "job", "document", "원본을 다시 올려 주세요."))
                .isInstanceOf(IllegalTransactionStateException.class);

        verifyNoInteractions(notificationRepository, fcmTokenRepository, outboxRepository);
        assertThat(transactionManager.commitCount).isZero();
    }

    @Test
    void customRejectionUsesTheSameBodyInInboxAndOutboxWithExistingFailureNavigation() throws Exception {
        String message = "계약서 두 번째 장을 다시 올려 주세요.";
        given(notificationRepository.save(any(Notification.class))).willAnswer(invocation -> {
            Notification notification = invocation.getArgument(0);
            ReflectionTestUtils.setField(notification, "notificationId", 78L);
            return notification;
        });
        given(fcmTokenRepository.findAllByUserIdAndDeletedAtIsNull(7L))
                .willReturn(List.of(FcmTokenFixture.builder()
                        .fcmTokenId(9L)
                        .userId(7L)
                        .value("token-1")
                        .build()));
        ContractResultNotificationAppender appender = transactionalAppender();

        new TransactionTemplate(transactionManager)
                .executeWithoutResult(status -> appender.appendRejection(7L, "job-1", "document-1", message));

        ArgumentCaptor<Notification> notificationCaptor = ArgumentCaptor.forClass(Notification.class);
        verify(notificationRepository).save(notificationCaptor.capture());
        Notification notification = notificationCaptor.getValue();
        assertThat(notification.getTitle()).isEqualTo("계약서 등록 실패");
        assertThat(notification.getContent()).isEqualTo(message);
        assertThat(notification.getType()).isEqualTo(NotificationType.CONTRACT_FAILED);
        assertThat(notification.getTenantId()).isNull();
        verify(outboxRepository).saveAll(outboxesCaptor.capture());
        PushContent payload =
                mapper.readValue(outboxesCaptor.getValue().getFirst().getPayloadJson(), PushContent.class);
        assertThat(payload.title()).isEqualTo("계약서 등록 실패");
        assertThat(payload.body()).isEqualTo(message);
        assertThat(payload.data())
                .containsEntry("type", "CONTRACT_FAILED")
                .containsEntry("notificationId", "78")
                .containsEntry("jobId", "job-1")
                .containsEntry("registeredCount", "0")
                .containsEntry("failedCount", "1")
                .containsEntry("documentId", "document-1")
                .doesNotContainKey("tenantId");
        assertThat(transactionManager.commitCount).isEqualTo(1);
    }

    private ContractResultNotificationAppender transactionalAppender() {
        ProxyFactory proxyFactory = new ProxyFactory(new ContractResultNotificationAppender(
                new ContractResultNotificationFactory(CLOCK),
                new NotificationAppender(notificationRepository),
                new NotificationOutboxWriter(fcmTokenRepository, outboxRepository, mapper)));
        proxyFactory.setProxyTargetClass(true);
        proxyFactory.addAdvice(
                new TransactionInterceptor(transactionManager, new AnnotationTransactionAttributeSource()));
        return (ContractResultNotificationAppender) proxyFactory.getProxy();
    }

    private static final class TestTransactionManager extends AbstractPlatformTransactionManager {

        private int commitCount;

        @Override
        protected Object doGetTransaction() {
            return new Object();
        }

        @Override
        protected boolean isExistingTransaction(Object transaction) {
            return TransactionSynchronizationManager.isActualTransactionActive();
        }

        @Override
        protected void doBegin(Object transaction, TransactionDefinition definition) {}

        @Override
        protected void doCommit(DefaultTransactionStatus status) {
            commitCount++;
        }

        @Override
        protected void doRollback(DefaultTransactionStatus status) {}
    }
}
