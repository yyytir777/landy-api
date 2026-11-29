package com.landy.batch.maintenance.implementation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.LocalDateTime;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.springframework.aop.framework.ProxyFactory;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.AnnotationTransactionAttributeSource;
import org.springframework.transaction.interceptor.TransactionInterceptor;
import org.springframework.transaction.support.AbstractPlatformTransactionManager;
import org.springframework.transaction.support.DefaultTransactionStatus;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** 정기 만료가 후보 조회를 트랜잭션 없이 하고 요청마다 별도 쓰기 트랜잭션으로 마감하는지 실제 Spring 프록시로 확인한다. */
class MaintenanceExpiryTransactionBoundaryTest {

    @Test
    void scheduledExpiryDoesNotWrapAllRequestUpdatesInOneTransaction() {
        LocalDateTime cutoff = LocalDateTime.of(2026, 9, 30, 3, 0);
        MaintenanceExpiryReader maintenanceExpiryReader = mock(MaintenanceExpiryReader.class);
        when(maintenanceExpiryReader.findExpired(cutoff, 0L, 51)).thenAnswer(invocation -> {
            assertThat(TransactionSynchronizationManager.isActualTransactionActive())
                    .isFalse();
            return List.of(1L, 2L);
        });
        MaintenanceRequestExpiryWriter maintenanceRequestExpiryWriter =
                mock(MaintenanceRequestExpiryWriter.class, invocation -> {
                    assertThat(TransactionSynchronizationManager.isActualTransactionActive())
                            .isTrue();
                    assertThat(TransactionSynchronizationManager.isCurrentTransactionReadOnly())
                            .isFalse();
                    return null;
                });
        MaintenanceExpiryProcessor maintenanceExpiryProcessor = transactional(
                new MaintenanceExpiryProcessor(maintenanceExpiryReader, transactional(maintenanceRequestExpiryWriter)));

        maintenanceExpiryProcessor.expireBatch(cutoff, 0L, 50);

        verify(maintenanceRequestExpiryWriter).expire(1L, cutoff);
        verify(maintenanceRequestExpiryWriter).expire(2L, cutoff);
        assertThat(TransactionSynchronizationManager.isActualTransactionActive())
                .isFalse();
    }

    @SuppressWarnings("unchecked")
    private <T> T transactional(T target) {
        ProxyFactory proxyFactory = new ProxyFactory(target);
        proxyFactory.setProxyTargetClass(true);
        proxyFactory.addAdvice(
                new TransactionInterceptor(new TestTransactionManager(), new AnnotationTransactionAttributeSource()));
        return (T) proxyFactory.getProxy();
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
