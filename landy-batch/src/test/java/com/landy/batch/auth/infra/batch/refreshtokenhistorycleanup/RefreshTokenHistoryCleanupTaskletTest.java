package com.landy.batch.auth.infra.batch.refreshtokenhistorycleanup;

import static com.landy.batch.auth.infra.batch.refreshtokenhistorycleanup.RefreshTokenHistoryCleanupJobConfig.REFRESH_TOKEN_HISTORY_CLEANUP_JOB_NAME;
import static com.landy.batch.auth.infra.batch.refreshtokenhistorycleanup.RefreshTokenHistoryCleanupJobConfig.REFRESH_TOKEN_HISTORY_CLEANUP_STEP_NAME;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

import java.time.LocalDateTime;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.batch.core.job.JobExecution;
import org.springframework.batch.core.job.JobInstance;
import org.springframework.batch.core.job.parameters.JobParameters;
import org.springframework.batch.core.scope.context.ChunkContext;
import org.springframework.batch.core.scope.context.StepContext;
import org.springframework.batch.core.step.StepContribution;
import org.springframework.batch.core.step.StepExecution;
import org.springframework.batch.infrastructure.repeat.RepeatStatus;

@ExtendWith(MockitoExtension.class)
class RefreshTokenHistoryCleanupTaskletTest {

    private static final LocalDateTime EXPIRED_BEFORE = LocalDateTime.of(2026, 9, 2, 0, 0);

    @Mock
    private RefreshTokenHistoryCleaner refreshTokenHistoryCleaner;

    @Test
    void shortBatchFinishesWhenNoExpiredRowsRemain() {
        given(refreshTokenHistoryCleaner.deleteExpiredTokens(EXPIRED_BEFORE, 500))
                .willReturn(37);
        given(refreshTokenHistoryCleaner.hasExpiredTokens(EXPIRED_BEFORE)).willReturn(false);
        RefreshTokenHistoryCleanupTasklet tasklet = tasklet(20);
        StepContribution contribution = contribution();

        RepeatStatus result = tasklet.execute(contribution, chunkContext(contribution));

        assertThat(result).isEqualTo(RepeatStatus.FINISHED);
        assertThat(contribution.getWriteCount()).isEqualTo(37);
        verify(refreshTokenHistoryCleaner).hasExpiredTokens(EXPIRED_BEFORE);
    }

    @Test
    void shortBatchContinuesWhenSkipLockedRowsRemain() {
        given(refreshTokenHistoryCleaner.deleteExpiredTokens(EXPIRED_BEFORE, 500))
                .willReturn(37);
        given(refreshTokenHistoryCleaner.hasExpiredTokens(EXPIRED_BEFORE)).willReturn(true);
        RefreshTokenHistoryCleanupTasklet tasklet = tasklet(20);
        StepContribution contribution = contribution();

        RepeatStatus result = tasklet.execute(contribution, chunkContext(contribution));

        assertThat(result).isEqualTo(RepeatStatus.CONTINUABLE);
    }

    @Test
    void fullBatchContinuesUntilExecutionLimit() {
        given(refreshTokenHistoryCleaner.deleteExpiredTokens(EXPIRED_BEFORE, 500))
                .willReturn(500);
        RefreshTokenHistoryCleanupTasklet tasklet = tasklet(3);
        StepContribution contribution = contribution();
        ChunkContext chunkContext = chunkContext(contribution);

        assertThat(tasklet.execute(contribution, chunkContext)).isEqualTo(RepeatStatus.CONTINUABLE);
        assertThat(tasklet.execute(contribution, chunkContext)).isEqualTo(RepeatStatus.CONTINUABLE);

        verify(refreshTokenHistoryCleaner, times(2)).deleteExpiredTokens(EXPIRED_BEFORE, 500);
        verify(refreshTokenHistoryCleaner, never()).hasExpiredTokens(EXPIRED_BEFORE);
    }

    @Test
    void exactLimitFinishesWhenNoExpiredRowsRemain() {
        given(refreshTokenHistoryCleaner.deleteExpiredTokens(EXPIRED_BEFORE, 500))
                .willReturn(500);
        given(refreshTokenHistoryCleaner.hasExpiredTokens(EXPIRED_BEFORE)).willReturn(false);
        RefreshTokenHistoryCleanupTasklet tasklet = tasklet(1);
        StepContribution contribution = contribution();

        assertThat(tasklet.execute(contribution, chunkContext(contribution))).isEqualTo(RepeatStatus.FINISHED);

        verify(refreshTokenHistoryCleaner).hasExpiredTokens(EXPIRED_BEFORE);
    }

    @Test
    void remainingBacklogAfterLimitFailsExecutionForSameDateRetry() {
        given(refreshTokenHistoryCleaner.deleteExpiredTokens(EXPIRED_BEFORE, 500))
                .willReturn(500);
        given(refreshTokenHistoryCleaner.hasExpiredTokens(EXPIRED_BEFORE)).willReturn(true);
        RefreshTokenHistoryCleanupTasklet tasklet = tasklet(1);
        StepContribution contribution = contribution();

        assertThatThrownBy(() -> tasklet.execute(contribution, chunkContext(contribution)))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("processedBatches=1");

        assertThat(contribution.getWriteCount()).isEqualTo(500);
    }

    @Test
    void rejectsNonPositiveLimitsBeforeDeleting() {
        assertThatThrownBy(
                        () -> new RefreshTokenHistoryCleanupTasklet(refreshTokenHistoryCleaner, EXPIRED_BEFORE, 0, 1))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("batch-size");
        assertThatThrownBy(
                        () -> new RefreshTokenHistoryCleanupTasklet(refreshTokenHistoryCleaner, EXPIRED_BEFORE, 1, 0))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("max-batches-per-run");

        verify(refreshTokenHistoryCleaner, never()).deleteExpiredTokens(EXPIRED_BEFORE, 500);
    }

    private RefreshTokenHistoryCleanupTasklet tasklet(int maxBatchesPerExecution) {
        return new RefreshTokenHistoryCleanupTasklet(
                refreshTokenHistoryCleaner, EXPIRED_BEFORE, 500, maxBatchesPerExecution);
    }

    private StepContribution contribution() {
        JobExecution jobExecution =
                new JobExecution(1L, new JobInstance(1L, REFRESH_TOKEN_HISTORY_CLEANUP_JOB_NAME), new JobParameters());
        StepExecution stepExecution = new StepExecution(1L, REFRESH_TOKEN_HISTORY_CLEANUP_STEP_NAME, jobExecution);
        return new StepContribution(stepExecution);
    }

    private ChunkContext chunkContext(StepContribution contribution) {
        return new ChunkContext(new StepContext(contribution.getStepExecution()));
    }
}
