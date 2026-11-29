package com.landy.batch.notification.infra.batch.dailynotification;

import static com.landy.batch.notification.infra.batch.dailynotification.DailyNotificationOutboxDispatchTasklet.DAILY_NOTIFICATION_OUTBOX_DISPATCH_TASKLET_NAME;
import static com.landy.batch.notification.infra.batch.dailynotification.DailyNotificationOutboxWriter.DAILY_NOTIFICATION_OUTBOX_WRITER_NAME;
import static com.landy.batch.notification.infra.batch.dailynotification.DailyNotificationProcessor.DAILY_NOTIFICATION_PROCESSOR_NAME;
import static com.landy.batch.notification.infra.batch.dailynotification.DailyNotificationUserIdReader.DAILY_NOTIFICATION_USER_ID_READER_NAME;

import java.time.LocalDate;

import jakarta.persistence.EntityManagerFactory;

import org.springframework.batch.core.ExitStatus;
import org.springframework.batch.core.configuration.annotation.StepScope;
import org.springframework.batch.core.job.Job;
import org.springframework.batch.core.job.builder.JobBuilder;
import org.springframework.batch.core.job.builder.JobFlowBuilder;
import org.springframework.batch.core.job.parameters.DefaultJobParametersValidator;
import org.springframework.batch.core.job.parameters.JobParametersValidator;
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
import com.landy.batch.notification.application.DailyNotificationGenerator;
import com.landy.batch.notification.application.dto.PreparedDailyNotificationUser;
import com.landy.batch.notification.application.send.NotificationDispatchService;

/** 일일 예약 알림 생성 Job과 사용자 단위 chunk Step을 구성한다. */
@Configuration(proxyBeanMethods = false)
public class DailyNotificationJobConfig {

    // 이 Job의 정의(Step 구성·처리 규칙)를 의미 있게 바꾸면 DateBasedBatchJobLauncher의 LAUNCH_SPECS에서
    // 버전을 올린다. 실행 이력에 jobVersion으로 남아 어느 정의로 돈 실행인지 구분된다.
    public static final String DAILY_NOTIFICATION_JOB_NAME = "dailyNotificationJob";
    public static final String DAILY_NOTIFICATION_GENERATION_STEP_NAME =
            BatchStepMetadata.DAILY_NOTIFICATION_GENERATION_STEP_NAME;
    public static final String DAILY_NOTIFICATION_OUTBOX_DISPATCH_STEP_NAME =
            BatchStepMetadata.DAILY_NOTIFICATION_OUTBOX_DISPATCH_STEP_NAME;
    public static final String TARGET_DATE_PARAMETER = DateBasedBatchJobLauncher.TARGET_DATE_PARAMETER;

    private static final String COMPLETED_EXIT_CODE = ExitStatus.COMPLETED.getExitCode();

    /** targetDate가 없는 실행을 거부한다. 두 번째 인자는 optional 키 목록이며, 비워두면 나머지 파라미터는 검사하지 않는다. */
    private static final JobParametersValidator TARGET_DATE_VALIDATOR =
            new DefaultJobParametersValidator(new String[] {TARGET_DATE_PARAMETER}, new String[0]);

    @Bean(name = DAILY_NOTIFICATION_JOB_NAME)
    Job dailyNotificationJob(
            JobRepository jobRepository,
            @Qualifier(DAILY_NOTIFICATION_GENERATION_STEP_NAME) Step notificationGenerationStep,
            @Qualifier(DAILY_NOTIFICATION_OUTBOX_DISPATCH_STEP_NAME) Step outboxDispatchStep,
            BatchJobOutcomeListener globalOutcomeLoggingListener) {
        JobFlowBuilder flow = new JobBuilder(DAILY_NOTIFICATION_JOB_NAME, jobRepository)
                .validator(TARGET_DATE_VALIDATOR)
                .listener(globalOutcomeLoggingListener)
                .flow(notificationGenerationStep);
        // FlowBuilder는 호출할 때마다 자기 자신을 변경한다. 아래는 노드별로 나가는 간선이며, 반환값을 쓰지 않는 것이 정상이다.
        // "COMPLETED*"는 정상 종료한 모든 exit code(COMPLETED, COMPLETED_WITH_USER_FAILURES)를 받는다.
        // 실패한 Step은 다른 Step으로 보내지 않는다. StepState가 새 Step을 시작하기 전에 직전 실패 Step을
        // ABANDONED로 올리는데(JobFlowExecutor.abandonStepExecution), ABANDONED는 allowStartIfComplete와
        // 무관하게 재시작에서 건너뛰어져 그날치 재생이 영구히 막힌다.
        flow.from(notificationGenerationStep).on("COMPLETED*").to(outboxDispatchStep);
        flow.from(notificationGenerationStep).on("*").fail();
        flow.from(outboxDispatchStep).on(COMPLETED_EXIT_CODE).end();
        flow.from(outboxDispatchStep).on("*").fail();
        return flow.end().build();
    }

    @Bean(name = DAILY_NOTIFICATION_GENERATION_STEP_NAME)
    Step generateDailyNotificationByUserStep(
            JobRepository jobRepository,
            @Qualifier(DAILY_NOTIFICATION_USER_ID_READER_NAME) DailyNotificationUserIdReader userIdReader,
            @Qualifier(DAILY_NOTIFICATION_PROCESSOR_NAME) DailyNotificationProcessor userNotificationProcessor,
            @Qualifier(DAILY_NOTIFICATION_OUTBOX_WRITER_NAME) DailyNotificationOutboxWriter notificationOutboxWriter,
            @Value("${notification.schedule.chunk-size:10}") int chunkSize) {
        // writer가 StepExecutionListener도 구현하므로 ChunkOrientedStepBuilder가 리스너로 자동 등록한다.
        // faultTolerant는 쓰지 않는다. 실패 chunk를 item 단위로 재실행(scan mode)하는 대신 processor와 writer가
        // 사용자마다 예외를 잡고, 실제 DB 트랜잭션은 사용자별 저장 서비스가 연다.
        return new StepBuilder(DAILY_NOTIFICATION_GENERATION_STEP_NAME, jobRepository)
                .<Long, PreparedDailyNotificationUser>chunk(chunkSize)
                .reader(userIdReader)
                .processor(userNotificationProcessor)
                .writer(notificationOutboxWriter)
                .allowStartIfComplete(true)
                .build();
    }

    /**
     * 생성 Step이 적재한 outbox를 같은 실행 안에서 비운다.
     *
     * <p>chunk 빌더와 달리 tasklet 빌더는 리스너를 자동 등록하지 않으므로(AbstractTaskletStepBuilder는
     * chunk 리스너만 등록한다) tasklet을 StepExecutionListener로 명시 등록한다.
     */
    @Bean(name = DAILY_NOTIFICATION_OUTBOX_DISPATCH_STEP_NAME)
    Step dispatchDailyNotificationOutboxStep(
            JobRepository jobRepository,
            @Qualifier(DAILY_NOTIFICATION_OUTBOX_DISPATCH_TASKLET_NAME) DailyNotificationOutboxDispatchTasklet outboxDispatchTasklet) {
        return new StepBuilder(DAILY_NOTIFICATION_OUTBOX_DISPATCH_STEP_NAME, jobRepository)
                .tasklet(outboxDispatchTasklet, new ResourcelessTransactionManager())
                .listener(outboxDispatchTasklet)
                .allowStartIfComplete(true)
                .build();
    }

    @Bean(name = DAILY_NOTIFICATION_OUTBOX_DISPATCH_TASKLET_NAME)
    DailyNotificationOutboxDispatchTasklet dailyNotificationOutboxDispatchTasklet(
            NotificationDispatchService notificationDispatchService,
            @Value("${notification.schedule.dispatch-size:100}") int dispatchSize) {
        return new DailyNotificationOutboxDispatchTasklet(notificationDispatchService, dispatchSize);
    }

    @Bean(name = DAILY_NOTIFICATION_USER_ID_READER_NAME)
    @StepScope
    DailyNotificationUserIdReader dailyNotificationUserIdReader(
            EntityManagerFactory entityManagerFactory,
            @Value("${notification.schedule.user-page-size:100}") int userPageSize) {
        return new DailyNotificationUserIdReader(entityManagerFactory, userPageSize);
    }

    @Bean(name = DAILY_NOTIFICATION_PROCESSOR_NAME)
    @StepScope
    DailyNotificationProcessor dailyNotificationProcessor(
            DailyNotificationGenerator notificationGenerator,
            @Value("#{jobParameters['targetDate']}") LocalDate targetDate) {
        return new DailyNotificationProcessor(notificationGenerator, targetDate);
    }

    @Bean(name = DAILY_NOTIFICATION_OUTBOX_WRITER_NAME)
    @StepScope
    DailyNotificationOutboxWriter dailyNotificationOutboxWriter(
            DailyNotificationGenerator notificationGenerator,
            @Value("#{jobParameters['targetDate']}") LocalDate targetDate) {
        return new DailyNotificationOutboxWriter(notificationGenerator, targetDate);
    }
}
