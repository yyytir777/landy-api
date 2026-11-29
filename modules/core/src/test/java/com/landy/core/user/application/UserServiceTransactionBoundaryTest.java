package com.landy.core.user.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.time.Clock;

import org.junit.jupiter.api.Test;
import org.mockito.InOrder;
import org.springframework.aop.framework.ProxyFactory;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.AnnotationTransactionAttributeSource;
import org.springframework.transaction.interceptor.TransactionInterceptor;
import org.springframework.transaction.support.AbstractPlatformTransactionManager;
import org.springframework.transaction.support.DefaultTransactionStatus;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import com.landy.core.fixture.UserFixture;
import com.landy.core.user.domain.entity.User;
import com.landy.core.user.implementation.AccountDeletionManager;
import com.landy.core.user.implementation.UserNotificationSettingsUpdater;
import com.landy.core.user.implementation.UserProfileLoadedEventPublisher;
import com.landy.core.user.implementation.UserReader;
import com.landy.core.user.implementation.UserWriter;
import com.landy.usecases.user.application.dto.UpdateNotificationSettingsCommand;
import com.landy.usecases.user.application.dto.UserWithdrawalCommand;

/** 실제 Spring 프록시로 facade 통합 뒤 외부 호출과 조회·쓰기의 트랜잭션 경계를 확인한다. */
class UserServiceTransactionBoundaryTest {

    private final UserReader userReader = mock(UserReader.class);
    private final UserProfileLoadedEventPublisher userProfileLoadedEventPublisher =
            mock(UserProfileLoadedEventPublisher.class);
    private final AccountDeletionManager accountDeletionManager = mock(AccountDeletionManager.class);
    private final UserWriter userWriter = new UserWriter(Clock.systemUTC());

    @Test
    void selfDeletionDoesNotOpenTransactionAroundExternalRevocation() {
        doAnswer(invocation -> {
                    assertThat(TransactionSynchronizationManager.isActualTransactionActive())
                            .isFalse();
                    return null;
                })
                .when(accountDeletionManager)
                .deleteMe(7L);

        userService().deleteMe(7L);

        verify(accountDeletionManager).deleteMe(7L);
        verifyNoInteractions(userReader, userProfileLoadedEventPublisher);
    }

    @Test
    void 의견이_있는_탈퇴도_외부_철회_호출을_트랜잭션으로_감싸지_않는다() {
        UserWithdrawalCommand command = new UserWithdrawalCommand(null, "직접 입력한 이유");
        doAnswer(invocation -> {
                    assertThat(TransactionSynchronizationManager.isActualTransactionActive())
                            .isFalse();
                    return null;
                })
                .when(accountDeletionManager)
                .deleteMe(7L, command);

        userService().deleteMe(7L, command);

        verify(accountDeletionManager).deleteMe(7L, command);
        verifyNoInteractions(userReader, userProfileLoadedEventPublisher);
    }

    @Test
    void profileAndSettingsQueriesKeepReadOnlyTransactions() {
        User user = UserFixture.builder().userId(7L).build();
        doAnswer(invocation -> {
                    assertReadOnlyTransaction();
                    return null;
                })
                .when(userProfileLoadedEventPublisher)
                .publish(user);
        when(userReader.getActive(7L)).thenAnswer(invocation -> {
            assertReadOnlyTransaction();
            return user;
        });
        UserService userService = userService();

        userService.getMe(7L);
        userService.getNotificationSettings(7L);

        assertThat(TransactionSynchronizationManager.isActualTransactionActive())
                .isFalse();
        InOrder profileOrder = inOrder(userReader, userProfileLoadedEventPublisher);
        profileOrder.verify(userReader).getActive(7L);
        profileOrder.verify(userProfileLoadedEventPublisher).publish(user);
        verify(userProfileLoadedEventPublisher, times(1)).publish(user);
    }

    @Test
    void settingsUpdatesOpenWriteTransactions() {
        User user = UserFixture.builder().userId(7L).build();
        when(userReader.getActive(7L)).thenAnswer(invocation -> {
            assertThat(TransactionSynchronizationManager.isActualTransactionActive())
                    .isTrue();
            assertThat(TransactionSynchronizationManager.isCurrentTransactionReadOnly())
                    .isFalse();
            return user;
        });
        UserNotificationSettingsUpdater userNotificationSettingsUpdater =
                transactional(new UserNotificationSettingsUpdater(userReader), UserNotificationSettingsUpdater.class);

        userNotificationSettingsUpdater.update(
                7L, new UpdateNotificationSettingsCommand(null, false, null, null, false));
        userNotificationSettingsUpdater.update(
                7L, new UpdateNotificationSettingsCommand(false, null, null, null, null));

        assertThat(user.getNotifyDue()).isFalse();
        assertThat(user.getNotifyOverdue()).isFalse();
        assertThat(user.getNotifyContractExpiry()).isTrue();
        assertThat(user.isAlimtalkEnabled()).isFalse();
    }

    private UserService userService() {
        return transactional(
                new UserService(
                        userReader,
                        userWriter,
                        new UserNotificationSettingsUpdater(userReader),
                        userProfileLoadedEventPublisher,
                        accountDeletionManager),
                UserService.class);
    }

    private void assertReadOnlyTransaction() {
        assertThat(TransactionSynchronizationManager.isActualTransactionActive())
                .isTrue();
        assertThat(TransactionSynchronizationManager.isCurrentTransactionReadOnly())
                .isTrue();
    }

    private <T> T transactional(T target, Class<T> type) {
        ProxyFactory proxyFactory = new ProxyFactory(target);
        proxyFactory.setProxyTargetClass(true);
        proxyFactory.addAdvice(
                new TransactionInterceptor(new TestTransactionManager(), new AnnotationTransactionAttributeSource()));
        return type.cast(proxyFactory.getProxy());
    }

    /** 저장소 없이 Spring의 실제 트랜잭션 동기화와 annotation 해석만 실행한다. */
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
