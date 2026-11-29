package com.landy.batch.auth.infra.batch.refreshtokenhistorycleanup;

import static com.landy.batch.auth.infra.batch.refreshtokenhistorycleanup.RefreshTokenHistoryCleanupTasklet.REFRESH_TOKEN_HISTORY_CLEANUP_TASKLET_NAME;

import java.time.LocalDate;

import org.springframework.batch.core.configuration.annotation.StepScope;
import org.springframework.batch.core.job.Job;
import org.springframework.batch.core.job.builder.JobBuilder;
import org.springframework.batch.core.job.parameters.DefaultJobParametersValidator;
import org.springframework.batch.core.repository.JobRepository;
import org.springframework.batch.core.step.Step;
import org.springframework.batch.core.step.builder.StepBuilder;
import org.springframework.batch.infrastructure.support.transaction.ResourcelessTransactionManager;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import com.landy.batch.global.domain.batch.BatchStepMetadata;
import com.landy.batch.global.infra.batch.launch.DateBasedBatchJobLauncher;
import com.landy.batch.global.infra.batch.operations.BatchJobOutcomeListener;

/** 날짜별 만료 기준이 고정된 refresh token 이력 정리 Job을 구성한다. */
@Configuration(proxyBeanMethods = false)
public class RefreshTokenHistoryCleanupJobConfig {

    // 이 Job의 정의(Step 구성·처리 규칙)를 의미 있게 바꾸면 DateBasedBatchJobLauncher의 LAUNCH_SPECS에서
    // 버전을 올린다. 실행 이력에 jobVersion으로 남아 어느 정의로 돈 실행인지 구분된다.
    public static final String REFRESH_TOKEN_HISTORY_CLEANUP_JOB_NAME = "refreshTokenHistoryCleanupJob";
    public static final String REFRESH_TOKEN_HISTORY_CLEANUP_STEP_NAME =
            BatchStepMetadata.REFRESH_TOKEN_HISTORY_CLEANUP_STEP_NAME;
    public static final String TARGET_DATE_PARAMETER = DateBasedBatchJobLauncher.TARGET_DATE_PARAMETER;

    @Bean(name = REFRESH_TOKEN_HISTORY_CLEANUP_JOB_NAME)
    Job refreshTokenHistoryCleanupJob(
            JobRepository jobRepository,
            @Qualifier(REFRESH_TOKEN_HISTORY_CLEANUP_STEP_NAME) Step refreshTokenHistoryCleanupStep,
            BatchJobOutcomeListener globalOutcomeLoggingListener) {
        return new JobBuilder(REFRESH_TOKEN_HISTORY_CLEANUP_JOB_NAME, jobRepository)
                .validator(new DefaultJobParametersValidator(new String[] {TARGET_DATE_PARAMETER}, new String[0]))
                .listener(globalOutcomeLoggingListener)
                .start(refreshTokenHistoryCleanupStep)
                .build();
    }

    @Bean(name = REFRESH_TOKEN_HISTORY_CLEANUP_STEP_NAME)
    Step deleteExpiredRefreshTokenHistoryStep(
            JobRepository jobRepository,
            @Qualifier(REFRESH_TOKEN_HISTORY_CLEANUP_TASKLET_NAME) RefreshTokenHistoryCleanupTasklet refreshTokenHistoryCleanupTasklet) {
        // Step 자체는 resourceless transaction을 사용한다. 실제 DELETE는 RefreshTokenHistoryCleaner가
        // repeat마다 독립된 JPA transaction으로 커밋해 다음 실행에서 멱등하게 이어받는다.
        return new StepBuilder(REFRESH_TOKEN_HISTORY_CLEANUP_STEP_NAME, jobRepository)
                .tasklet(refreshTokenHistoryCleanupTasklet, new ResourcelessTransactionManager())
                .build();
    }

    @Bean(name = REFRESH_TOKEN_HISTORY_CLEANUP_TASKLET_NAME)
    @StepScope
    RefreshTokenHistoryCleanupTasklet refreshTokenHistoryCleanupTasklet(
            RefreshTokenHistoryCleaner refreshTokenHistoryCleaner,
            @Value("#{jobParameters['targetDate']}") LocalDate targetDate,
            @Value("${jwt.refresh-cleanup.batch-size:500}") int batchSize,
            @Value("${jwt.refresh-cleanup.max-batches-per-run:20}") int maxBatchesPerExecution) {
        // DB의 timestamp without time zone은 서비스 기준 시각인 Asia/Seoul LocalDateTime으로 저장한다.
        return new RefreshTokenHistoryCleanupTasklet(
                refreshTokenHistoryCleaner, targetDate.atStartOfDay(), batchSize, maxBatchesPerExecution);
    }
}
