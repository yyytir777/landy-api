package com.landy.batch.auth.infra.batch.refreshtokenhistorycleanup;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.verify;

import java.time.LocalDate;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.batch.core.BatchStatus;
import org.springframework.batch.core.job.Job;
import org.springframework.batch.core.job.JobExecution;
import org.springframework.batch.core.job.JobInstance;
import org.springframework.batch.core.job.parameters.InvalidJobParametersException;
import org.springframework.batch.core.job.parameters.JobParameters;
import org.springframework.batch.core.job.parameters.JobParametersBuilder;
import org.springframework.batch.core.repository.JobRepository;
import org.springframework.batch.core.repository.support.ResourcelessJobRepository;
import org.springframework.batch.core.step.Step;
import org.springframework.batch.infrastructure.item.ExecutionContext;

import com.landy.batch.global.infra.batch.operations.BatchJobOutcomeListener;

@ExtendWith(MockitoExtension.class)
class RefreshTokenHistoryCleanupJobConfigTest {

    private static final LocalDate TARGET_DATE = LocalDate.of(2026, 9, 2);

    @Mock
    private RefreshTokenHistoryCleaner refreshTokenHistoryCleaner;

    @Mock
    private BatchJobOutcomeListener outcomeListener;

    @Test
    void runsCleanupForTargetDateAndRecordsOutcome() throws Exception {
        given(refreshTokenHistoryCleaner.deleteExpiredTokens(TARGET_DATE.atStartOfDay(), 500))
                .willReturn(0);
        given(refreshTokenHistoryCleaner.hasExpiredTokens(TARGET_DATE.atStartOfDay()))
                .willReturn(false);
        RefreshTokenHistoryCleanupJobConfig config = new RefreshTokenHistoryCleanupJobConfig();
        JobRepository jobRepository = new ResourcelessJobRepository();
        RefreshTokenHistoryCleanupTasklet tasklet =
                config.refreshTokenHistoryCleanupTasklet(refreshTokenHistoryCleaner, TARGET_DATE, 500, 20);
        Step step = config.deleteExpiredRefreshTokenHistoryStep(jobRepository, tasklet);
        Job job = config.refreshTokenHistoryCleanupJob(jobRepository, step, outcomeListener);
        JobParameters parameters = new JobParametersBuilder()
                .addLocalDate(RefreshTokenHistoryCleanupJobConfig.TARGET_DATE_PARAMETER, TARGET_DATE)
                .toJobParameters();
        JobInstance instance = jobRepository.createJobInstance(job.getName(), parameters);
        JobExecution execution = jobRepository.createJobExecution(instance, parameters, new ExecutionContext());

        job.execute(execution);

        assertThat(execution.getStatus()).isEqualTo(BatchStatus.COMPLETED);
        verify(outcomeListener).afterJob(execution);
        verify(refreshTokenHistoryCleaner).deleteExpiredTokens(TARGET_DATE.atStartOfDay(), 500);
    }

    @Test
    void requiresOnlyIdentifyingTargetDateParameter() {
        RefreshTokenHistoryCleanupJobConfig config = new RefreshTokenHistoryCleanupJobConfig();
        JobRepository jobRepository = new ResourcelessJobRepository();
        Step step = config.deleteExpiredRefreshTokenHistoryStep(
                jobRepository,
                new RefreshTokenHistoryCleanupTasklet(refreshTokenHistoryCleaner, TARGET_DATE.atStartOfDay(), 500, 20));
        Job job = config.refreshTokenHistoryCleanupJob(jobRepository, step, outcomeListener);

        assertThatThrownBy(() -> job.getJobParametersValidator().validate(new JobParameters()))
                .isInstanceOf(InvalidJobParametersException.class);
    }
}
