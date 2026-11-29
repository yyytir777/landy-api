package com.landy.batch.subscription.infra.batch.reconciliation;

import static com.landy.batch.subscription.infra.batch.reconciliation.SubscriptionReconciliationJobConfig.SUBSCRIPTION_RECONCILIATION_JOB_NAME;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Objects;

import org.springframework.batch.core.job.Job;
import org.springframework.batch.core.job.JobExecution;
import org.springframework.batch.core.job.JobInstance;
import org.springframework.batch.core.job.parameters.InvalidJobParametersException;
import org.springframework.batch.core.job.parameters.JobParameters;
import org.springframework.batch.core.job.parameters.JobParametersBuilder;
import org.springframework.batch.core.launch.JobExecutionAlreadyRunningException;
import org.springframework.batch.core.launch.JobInstanceAlreadyCompleteException;
import org.springframework.batch.core.launch.JobOperator;
import org.springframework.batch.core.launch.JobRestartException;
import org.springframework.batch.core.repository.JobRepository;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.core.task.TaskRejectedException;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;
import org.springframework.stereotype.Component;

import lombok.extern.slf4j.Slf4j;

import com.landy.batch.global.config.BatchExecutorConfig;
import com.landy.batch.global.infra.batch.launch.BatchLaunchLock;

/**
 * 5분 UTC 구간으로 실행을 식별해 여러 JVM이 같은 복구 작업을 중복 시작하지 않게 한다.
 *
 * <p>날짜 기반 Job과 달리 이 Job에는 같은 식별 파라미터로 재시작하는 trigger가 없다. 일일 Job이 단일 worker를 쓰는 동안
 * 발화한 구간은 처리하지 못한 것이 아니라 다음 구간이 같은 DB queue를 이어서 처리하므로, 실행기 거절은 실패가 아닌
 * 건너뜀으로 기록한다. worker가 바쁘면 execution을 만들지 않아 관리자 이력에 거절 FAILED가 쌓이지 않는다.
 */
@Slf4j
@Component
public class SubscriptionReconciliationJobLauncher {

    public static final String WINDOW_START_PARAMETER = "windowStartEpochSecond";
    private static final long WINDOW_SECONDS = 300;
    // 롤링 배포의 구·신 실행기가 반드시 같은 시작 잠금을 사용해야 한다.
    private static final long LAUNCH_LOCK_KEY = 0x5355425245434F4EL;

    private final JobOperator jobOperator;
    private final JobRepository jobRepository;
    private final BatchLaunchLock batchLaunchLock;
    private final SubscriptionReconciliationHistoryCleaner subscriptionReconciliationHistoryCleaner;
    private final ThreadPoolTaskExecutor batchTaskExecutor;
    private final Clock clock;
    private final Job job;

    public SubscriptionReconciliationJobLauncher(
            JobOperator jobOperator,
            JobRepository jobRepository,
            BatchLaunchLock batchLaunchLock,
            SubscriptionReconciliationHistoryCleaner subscriptionReconciliationHistoryCleaner,
            @Qualifier(BatchExecutorConfig.BATCH_TASK_EXECUTOR) ThreadPoolTaskExecutor batchTaskExecutor,
            Clock clock,
            @Qualifier(SUBSCRIPTION_RECONCILIATION_JOB_NAME) Job job) {
        this.jobOperator = jobOperator;
        this.jobRepository = jobRepository;
        this.batchLaunchLock = batchLaunchLock;
        this.subscriptionReconciliationHistoryCleaner = subscriptionReconciliationHistoryCleaner;
        this.batchTaskExecutor = batchTaskExecutor;
        this.clock = clock;
        this.job = job;
    }

    public void launch(Instant now) {
        Objects.requireNonNull(now, "now는 필수입니다.");
        long windowStart = Math.floorDiv(now.getEpochSecond(), WINDOW_SECONDS) * WINDOW_SECONDS;
        JobParameters parameters = new JobParametersBuilder()
                .addLong(WINDOW_START_PARAMETER, windowStart)
                .addString("jobVersion", "v1", false)
                // 관리자의 기존 날짜 검색은 이 파라미터를 사용한다. 실행 식별은 오직 5분 UTC 구간이다.
                .addLocalDate("targetDate", LocalDate.ofInstant(now, clock.getZone()), false)
                .toJobParameters();
        batchLaunchLock.execute(LAUNCH_LOCK_KEY, () -> startWhileLocked(parameters, windowStart, now));
    }

    private void startWhileLocked(JobParameters parameters, long windowStart, Instant now) {
        try {
            if (batchTaskExecutor.getActiveCount() > 0) {
                log.info("다른 Batch가 실행 중이라 이번 구독 동기화 구간을 건너뜁니다: windowStart={}", windowStart);
            } else {
                start(parameters, windowStart);
            }
        } catch (JobExecutionAlreadyRunningException | JobInstanceAlreadyCompleteException alreadyStarted) {
            log.debug("해당 5분 구간의 구독 동기화 Batch는 이미 실행 중이거나 완료됐습니다.");
        } catch (JobRestartException | InvalidJobParametersException exception) {
            throw new IllegalStateException("구독 동기화 Batch를 시작할 수 없습니다.", exception);
        }
        subscriptionReconciliationHistoryCleaner.clean(now);
    }

    private void start(JobParameters parameters, long windowStart)
            throws JobExecutionAlreadyRunningException, JobInstanceAlreadyCompleteException, JobRestartException,
                    InvalidJobParametersException {
        JobInstance instance = jobRepository.getJobInstance(job.getName(), parameters);
        if (instance != null && jobRepository.getJobExecutions(instance).isEmpty()) {
            jobRepository.deleteJobInstance(instance);
        }
        JobExecution execution = jobOperator.start(job, parameters);
        String exitDescription = execution.getExitStatus().getExitDescription();
        if (execution.getStatus().isUnsuccessful()
                && exitDescription != null
                && exitDescription.contains(TaskRejectedException.class.getName())) {
            // 바쁨 확인과 시작 사이에 다른 Job이 먼저 worker를 잡은 경우다. 다음 구간이 같은 queue를 이어서 처리한다.
            log.info(
                    "Batch 실행기가 거절해 이번 구독 동기화 구간을 건너뜁니다: executionId={}, windowStart={}",
                    execution.getId(),
                    windowStart);
            return;
        }
        log.info("구독 동기화 Batch 시작: executionId={}, status={}", execution.getId(), execution.getStatus());
    }
}
