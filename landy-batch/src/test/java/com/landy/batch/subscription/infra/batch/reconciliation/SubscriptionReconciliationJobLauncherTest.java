package com.landy.batch.subscription.infra.batch.reconciliation;

import static com.landy.batch.subscription.infra.batch.reconciliation.SubscriptionReconciliationJobLauncher.WINDOW_START_PARAMETER;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.batch.core.BatchStatus;
import org.springframework.batch.core.ExitStatus;
import org.springframework.batch.core.job.Job;
import org.springframework.batch.core.job.JobExecution;
import org.springframework.batch.core.job.JobInstance;
import org.springframework.batch.core.job.parameters.JobParameters;
import org.springframework.batch.core.launch.JobOperator;
import org.springframework.batch.core.repository.JobRepository;
import org.springframework.core.task.TaskRejectedException;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;

class SubscriptionReconciliationJobLauncherTest {

    private final JobOperator operator = mock(JobOperator.class);
    private final JobRepository repository = mock(JobRepository.class);
    private final SubscriptionReconciliationHistoryCleaner cleaner =
            mock(SubscriptionReconciliationHistoryCleaner.class);
    private final ThreadPoolTaskExecutor executor = mock(ThreadPoolTaskExecutor.class);
    private final Job job = mock(Job.class);
    private final List<Long> lockKeys = new ArrayList<>();

    @Test
    void identifiesFiveMinuteWindowsWithoutMakingDefinitionVersionPartOfIdentity() throws Exception {
        given(job.getName()).willReturn("subscriptionReconciliationJob");
        JobExecution execution = new JobExecution(1L, new JobInstance(1L, job.getName()), new JobParameters());
        execution.setStatus(BatchStatus.STARTING);
        given(operator.start(any(Job.class), any(JobParameters.class))).willReturn(execution);
        SubscriptionReconciliationJobLauncher launcher = launcher();

        Instant now = Instant.parse("2026-10-06T12:07:31Z");
        launcher.launch(now);
        launcher.launch(now.plusSeconds(120));
        launcher.launch(now.plusSeconds(150));

        ArgumentCaptor<JobParameters> parameters = ArgumentCaptor.forClass(JobParameters.class);
        verify(operator, org.mockito.Mockito.times(3)).start(any(Job.class), parameters.capture());
        List<JobParameters> values = parameters.getAllValues();
        assertThat(values.get(0).getLong(WINDOW_START_PARAMETER))
                .isEqualTo(Instant.parse("2026-10-06T12:05:00Z").getEpochSecond());
        assertThat(values.get(1)).isEqualTo(values.get(0));
        assertThat(values.get(2).getLong(WINDOW_START_PARAMETER))
                .isEqualTo(Instant.parse("2026-10-06T12:10:00Z").getEpochSecond());
        assertThat(values.get(0).getParameter(WINDOW_START_PARAMETER).identifying())
                .isTrue();
        assertThat(values.get(0).getParameter("jobVersion").identifying()).isFalse();
        assertThat(values.get(0).getLocalDate("targetDate")).isEqualTo(LocalDate.of(2026, 10, 6));
        assertThat(values.get(0).getParameter("targetDate").identifying()).isFalse();
        assertThat(lockKeys).containsOnly(0x5355425245434F4EL);
    }

    @Test
    void skipsTheWindowWithoutAnExecutionWhileAnotherBatchHoldsTheSingleWorker() throws Exception {
        given(job.getName()).willReturn("subscriptionReconciliationJob");
        given(executor.getActiveCount()).willReturn(1);
        Instant now = Instant.parse("2026-10-06T12:07:31Z");

        assertThatCode(() -> launcher().launch(now)).doesNotThrowAnyException();

        // 구간 식별 Job은 재시작 trigger가 없으므로 거절 FAILED 이력을 만들지 않고 다음 구간이 queue를 이어 간다.
        verify(operator, never()).start(any(Job.class), any(JobParameters.class));
        verify(cleaner).clean(now);
    }

    @Test
    void treatsAnExecutorRejectionAsASkippedWindowInsteadOfAFailure() throws Exception {
        given(job.getName()).willReturn("subscriptionReconciliationJob");
        JobExecution rejected = new JobExecution(7L, new JobInstance(1L, job.getName()), new JobParameters());
        rejected.setStatus(BatchStatus.FAILED);
        rejected.setExitStatus(ExitStatus.FAILED.addExitDescription(new TaskRejectedException("busy")));
        given(operator.start(any(Job.class), any(JobParameters.class))).willReturn(rejected);
        Instant now = Instant.parse("2026-10-06T12:07:31Z");

        assertThatCode(() -> launcher().launch(now)).doesNotThrowAnyException();

        verify(cleaner).clean(now);
    }

    private SubscriptionReconciliationJobLauncher launcher() {
        return new SubscriptionReconciliationJobLauncher(
                operator,
                repository,
                (key, action) -> {
                    lockKeys.add(key);
                    action.run();
                },
                cleaner,
                executor,
                Clock.system(ZoneId.of("Asia/Seoul")),
                job);
    }
}
