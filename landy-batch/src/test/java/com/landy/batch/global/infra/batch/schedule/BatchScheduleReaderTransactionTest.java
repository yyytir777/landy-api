package com.landy.batch.global.infra.batch.schedule;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.context.annotation.Configuration;
import org.springframework.transaction.CannotCreateTransactionException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.EnableTransactionManagement;

import com.landy.batch.global.infra.batch.persistence.BatchScheduleRepository;

/** 트랜잭션 프록시의 진입 실패까지 포함해 기동 시 DB 연결 장애가 기본 예약을 없애지 않는지 검증한다. */
class BatchScheduleReaderTransactionTest {

    @Test
    void connectionFailureIsCaughtInsideTheFallbackBoundary() {
        BatchScheduleRepository repository = mock(BatchScheduleRepository.class);
        PlatformTransactionManager transactionManager = mock(PlatformTransactionManager.class);
        given(transactionManager.getTransaction(any()))
                .willThrow(new CannotCreateTransactionException("DB connection unavailable"));
        given(repository.findAllByScheduleKeyInOrderByScheduleKeyAsc(anyList()))
                .willThrow(new CannotCreateTransactionException("DB connection unavailable"));

        try (AnnotationConfigApplicationContext context = new AnnotationConfigApplicationContext()) {
            context.register(TransactionConfiguration.class);
            context.registerBean(PlatformTransactionManager.class, () -> transactionManager);
            context.registerBean(BatchScheduleRepository.class, () -> repository);
            context.registerBean(BatchScheduleReader.class);
            context.refresh();

            assertThat(context.getBean(BatchScheduleReader.class).readAll()).isEmpty();
            verify(repository).findAllByScheduleKeyInOrderByScheduleKeyAsc(anyList());
        }
    }

    @Configuration(proxyBeanMethods = false)
    @EnableTransactionManagement
    static class TransactionConfiguration {}
}
