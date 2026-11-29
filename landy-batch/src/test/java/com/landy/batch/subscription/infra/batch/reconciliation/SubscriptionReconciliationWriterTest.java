package com.landy.batch.subscription.infra.batch.reconciliation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.BDDMockito.willThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

import org.junit.jupiter.api.Test;
import org.springframework.batch.core.BatchStatus;
import org.springframework.batch.core.job.JobExecution;
import org.springframework.batch.core.job.JobInstance;
import org.springframework.batch.core.job.parameters.JobParameters;
import org.springframework.batch.core.step.StepExecution;
import org.springframework.batch.infrastructure.item.Chunk;

import com.landy.batch.subscription.application.SubscriptionReconciliationService;

class SubscriptionReconciliationWriterTest {

    @Test
    void providerFailureDoesNotBlockOtherUsersAndRemainsVisibleAsJobFailure() {
        SubscriptionReconciliationService service = mock(SubscriptionReconciliationService.class);
        willThrow(new IllegalStateException("provider unavailable"))
                .given(service)
                .reconcile(2L);
        SubscriptionReconciliationWriter writer = new SubscriptionReconciliationWriter(service);

        writer.write(Chunk.of(1L, 2L, 3L));

        verify(service).reconcile(1L);
        verify(service).reconcile(3L);
        StepExecution execution = new StepExecution(
                "reconcileSubscriptionsStep",
                new JobExecution(1L, new JobInstance(1L, "subscriptionReconciliationJob"), new JobParameters()));
        execution.setStatus(BatchStatus.COMPLETED);
        assertThat(writer.afterStep(execution).getExitCode()).isEqualTo("FAILED");
        assertThat(writer.afterStep(execution).getExitDescription()).contains("failedUsers=1");
    }
}
