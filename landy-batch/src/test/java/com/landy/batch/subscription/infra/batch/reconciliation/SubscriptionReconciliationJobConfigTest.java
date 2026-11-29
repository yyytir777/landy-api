package com.landy.batch.subscription.infra.batch.reconciliation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;

import javax.sql.DataSource;

import jakarta.persistence.EntityManagerFactory;

import org.junit.jupiter.api.Test;
import org.springframework.batch.core.BatchStatus;
import org.springframework.batch.core.job.Job;
import org.springframework.batch.core.job.JobExecution;
import org.springframework.batch.core.job.JobInstance;
import org.springframework.batch.core.job.parameters.JobParameters;
import org.springframework.batch.core.job.parameters.JobParametersBuilder;
import org.springframework.batch.core.repository.JobRepository;
import org.springframework.batch.core.repository.support.ResourcelessJobRepository;
import org.springframework.batch.core.step.Step;
import org.springframework.batch.infrastructure.item.ExecutionContext;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.support.JdbcTransactionManager;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.landy.batch.global.infra.batch.operations.BatchJobOutcomeListener;
import com.landy.batch.subscription.application.SubscriptionReconciliationService;
import com.landy.batch.subscription.implementation.SubscriptionReconciliationTargetReader;
import com.landy.core.subscription.domain.type.SubscriptionEnvironment;
import com.landy.core.subscription.implementation.sync.SubscriptionSyncClaim;
import com.landy.core.subscription.implementation.sync.SubscriptionSyncDispatcher;
import com.landy.core.subscription.implementation.sync.SubscriptionSyncRecorder;
import com.landy.core.subscription.infra.revenuecat.RevenueCatClient;
import com.landy.core.subscription.infra.revenuecat.RevenueCatProperties;

/** 실제 chunk Step을 실행해 DB 없는 chunk의 논리 트랜잭션과 실제 core Dispatcher의 호출 경계를 함께 검증한다. */
class SubscriptionReconciliationJobConfigTest {

    private static final Clock CLOCK = Clock.fixed(Instant.parse("2026-10-06T00:00:00Z"), ZoneOffset.UTC);

    @Test
    void actualDatabaseTransactionRemainsRejectedBeforeAnyProviderCall() {
        RevenueCatClient client = mock(RevenueCatClient.class);
        SubscriptionSyncDispatcher dispatcher = dispatcher(client);
        DataSource dataSource = new DriverManagerDataSource("jdbc:h2:mem:" + UUID.randomUUID(), "sa", "");
        TransactionTemplate databaseTransaction = new TransactionTemplate(new JdbcTransactionManager(dataSource));

        assertThatThrownBy(() -> databaseTransaction.executeWithoutResult(status -> dispatcher.reconcile(1L)))
                .isInstanceOf(IllegalStateException.class);
        verify(client, never()).fetch(any(), any(), any());
        assertThat(TransactionSynchronizationManager.isActualTransactionActive())
                .isFalse();
    }

    @Test
    void actualJobDispatchesEachUserWithoutDatabaseResourcesAndCompletes() throws Exception {
        RevenueCatClient client = mock(RevenueCatClient.class);
        given(client.fetch(any(), any(), any())).willAnswer(invocation -> {
            // 실제 Batch chunk의 논리 트랜잭션은 켜져 있으나 JDBC/JPA 트랜잭션은 없다.
            assertThat(TransactionSynchronizationManager.isActualTransactionActive())
                    .isTrue();
            assertThat(TransactionSynchronizationManager.getResourceMap().keySet())
                    .noneMatch(key -> key instanceof EntityManagerFactory || key instanceof DataSource);
            return List.of();
        });

        JobExecution execution = execute(dispatcher(client));

        assertThat(execution.getStatus()).isEqualTo(BatchStatus.COMPLETED);
        assertThat(execution.getStepExecutions())
                .singleElement()
                .satisfies(step -> assertThat(step.getReadCount()).isEqualTo(2));
        verify(client, times(2)).fetch(any(), any(), any());
        assertThat(TransactionSynchronizationManager.isActualTransactionActive())
                .isFalse();
    }

    private SubscriptionSyncDispatcher dispatcher(RevenueCatClient client) {
        SubscriptionSyncRecorder recorder = mock(SubscriptionSyncRecorder.class);
        RevenueCatProperties properties = mock(RevenueCatProperties.class);
        given(properties.enabled()).willReturn(true);
        given(properties.operationDeadline()).willReturn(Duration.ofSeconds(60));
        given(recorder.requestReconciliation(any())).willReturn(List.of(SubscriptionEnvironment.PRODUCTION));
        given(recorder.claim(any(), any()))
                .willAnswer(invocation -> new SubscriptionSyncRecorder.Work(
                        new SubscriptionSyncClaim(
                                invocation.getArgument(0),
                                UUID.randomUUID(),
                                SubscriptionEnvironment.PRODUCTION,
                                UUID.randomUUID(),
                                1,
                                0),
                        null));
        given(recorder.apply(any(), any())).willReturn(new SubscriptionSyncRecorder.ApplyResult(true, List.of()));
        return new SubscriptionSyncDispatcher(recorder, client, properties, CLOCK);
    }

    private JobExecution execute(SubscriptionSyncDispatcher dispatcher) throws Exception {
        SubscriptionReconciliationTargetReader targets = mock(SubscriptionReconciliationTargetReader.class);
        given(targets.readCandidates(CLOCK.instant(), 4)).willAnswer(invocation -> {
            // Spring Batch가 기본 chunk 트랜잭션을 실제로 활성화했음을 먼저 확인한다.
            assertThat(TransactionSynchronizationManager.isActualTransactionActive())
                    .isTrue();
            return List.of(1L, 2L);
        });
        SubscriptionReconciliationService service = new SubscriptionReconciliationService(targets, dispatcher);
        SubscriptionReconciliationJobConfig config = new SubscriptionReconciliationJobConfig();
        JobRepository repository = new ResourcelessJobRepository();
        SubscriptionReconciliationReader reader =
                new SubscriptionReconciliationReader(service, CLOCK, 4, Duration.ofMinutes(2));
        SubscriptionReconciliationWriter writer = new SubscriptionReconciliationWriter(service);
        Step step = config.reconcileSubscriptionsStep(repository, reader, writer);
        Job job = config.subscriptionReconciliationJob(repository, step, mock(BatchJobOutcomeListener.class));
        JobParameters parameters = new JobParametersBuilder()
                .addLong(
                        SubscriptionReconciliationJobLauncher.WINDOW_START_PARAMETER,
                        CLOCK.instant().getEpochSecond())
                .toJobParameters();
        JobInstance instance = repository.createJobInstance(job.getName(), parameters);
        JobExecution execution = repository.createJobExecution(instance, parameters, new ExecutionContext());
        job.execute(execution);
        return execution;
    }
}
