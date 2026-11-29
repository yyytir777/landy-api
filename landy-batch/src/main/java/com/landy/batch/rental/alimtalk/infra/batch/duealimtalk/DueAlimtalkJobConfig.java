package com.landy.batch.rental.alimtalk.infra.batch.duealimtalk;

import static com.landy.batch.rental.alimtalk.infra.batch.duealimtalk.DueAlimtalkOutboxDispatchTasklet.DUE_ALIMTALK_OUTBOX_DISPATCH_TASKLET_NAME;
import static com.landy.batch.rental.alimtalk.infra.batch.duealimtalk.DueAlimtalkOutboxWriter.DUE_ALIMTALK_OUTBOX_WRITER_NAME;
import static com.landy.batch.rental.alimtalk.infra.batch.duealimtalk.DueAlimtalkProcessor.DUE_ALIMTALK_PROCESSOR_NAME;
import static com.landy.batch.rental.alimtalk.infra.batch.duealimtalk.DueAlimtalkUserIdReader.DUE_ALIMTALK_USER_ID_READER_NAME;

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
import com.landy.batch.rental.alimtalk.application.DueAlimtalkGenerator;
import com.landy.batch.rental.alimtalk.application.DueAlimtalkOutboxDispatcher;
import com.landy.batch.rental.alimtalk.application.dto.PreparedDueAlimtalkUser;

/**
 * 납부일 알림톡 발송 Job과 임대인 단위 chunk Step을 구성한다.
 *
 * <p>이름의 {@code ByUser}는 <b>처리 단위</b>가 임대인이라는 뜻이다. 수신자는 임대인이 아니라 그 임대인이
 * 등록한 세입자다. 임대인별 bulk 조회로 준비하고, 저장·제출 실패는 임차인마다 격리한다.
 */
@Configuration(proxyBeanMethods = false)
public class DueAlimtalkJobConfig {

    // 이 Job의 정의(Step 구성·처리 규칙)를 의미 있게 바꾸면 DateBasedBatchJobLauncher의 LAUNCH_SPECS에서
    // 버전을 올린다. 실행 이력에 jobVersion으로 남아 어느 정의로 돈 실행인지 구분된다.
    public static final String DUE_ALIMTALK_JOB_NAME = "dueAlimtalkJob";
    public static final String DUE_ALIMTALK_GENERATION_STEP_NAME = BatchStepMetadata.DUE_ALIMTALK_GENERATION_STEP_NAME;
    public static final String DUE_ALIMTALK_OUTBOX_DISPATCH_STEP_NAME =
            BatchStepMetadata.DUE_ALIMTALK_OUTBOX_DISPATCH_STEP_NAME;
    public static final String TARGET_DATE_PARAMETER = DateBasedBatchJobLauncher.TARGET_DATE_PARAMETER;

    private static final String COMPLETED_EXIT_CODE = ExitStatus.COMPLETED.getExitCode();

    /** targetDate가 없는 실행을 거부한다. 두 번째 인자는 optional 키 목록이며, 비워두면 나머지 파라미터는 검사하지 않는다. */
    private static final JobParametersValidator TARGET_DATE_VALIDATOR =
            new DefaultJobParametersValidator(new String[] {TARGET_DATE_PARAMETER}, new String[0]);

    @Bean(name = DUE_ALIMTALK_JOB_NAME)
    Job dueAlimtalkJob(
            JobRepository jobRepository,
            @Qualifier(DUE_ALIMTALK_GENERATION_STEP_NAME) Step alimtalkGenerationStep,
            @Qualifier(DUE_ALIMTALK_OUTBOX_DISPATCH_STEP_NAME) Step outboxDispatchStep,
            BatchJobOutcomeListener globalOutcomeLoggingListener) {
        JobFlowBuilder flow = new JobBuilder(DUE_ALIMTALK_JOB_NAME, jobRepository)
                .validator(TARGET_DATE_VALIDATOR)
                .listener(globalOutcomeLoggingListener)
                .flow(alimtalkGenerationStep);
        // FlowBuilder는 호출할 때마다 자기 자신을 변경한다. 아래는 각 Step의 결과에 따른 전이이며,
        // 반환값을 쓰지 않는 것이 정상이다.
        // 부분 실패로 끝난 생성 Step도 성공한 outbox를 제출하도록 발송 Step으로 보낸다. 실패한 Step을 다른 Step으로 보내면
        // ABANDONED가 되어 그날치 재시작이 영구히 막힌다(docs/BATCH.md 참고).
        flow.from(alimtalkGenerationStep).on("COMPLETED*").to(outboxDispatchStep);
        flow.from(alimtalkGenerationStep).on("*").fail();
        flow.from(outboxDispatchStep).on(COMPLETED_EXIT_CODE).end();
        flow.from(outboxDispatchStep).on("*").fail();
        return flow.end().build();
    }

    /** 실제 저장은 application 서비스의 임차인별 트랜잭션이 담당하며 이 Step에서는 외부 발송을 하지 않는다. */
    @Bean(name = DUE_ALIMTALK_GENERATION_STEP_NAME)
    Step generateDueAlimtalkOutboxByUserStep(
            JobRepository jobRepository,
            @Qualifier(DUE_ALIMTALK_USER_ID_READER_NAME) DueAlimtalkUserIdReader userIdReader,
            @Qualifier(DUE_ALIMTALK_PROCESSOR_NAME) DueAlimtalkProcessor userAlimtalkProcessor,
            @Qualifier(DUE_ALIMTALK_OUTBOX_WRITER_NAME) DueAlimtalkOutboxWriter alimtalkOutboxWriter,
            @Value("${alimtalk.schedule.chunk-size:10}") int chunkSize) {
        if (chunkSize <= 0) {
            throw new IllegalArgumentException("alimtalk.schedule.chunk-size는 양수여야 합니다.");
        }
        // writer가 StepExecutionListener도 구현하므로 ChunkOrientedStepBuilder가 리스너로 자동 등록한다.
        return new StepBuilder(DUE_ALIMTALK_GENERATION_STEP_NAME, jobRepository)
                .<Long, PreparedDueAlimtalkUser>chunk(chunkSize)
                .reader(userIdReader)
                .processor(userAlimtalkProcessor)
                .writer(alimtalkOutboxWriter)
                .allowStartIfComplete(true)
                .build();
    }

    /** 저장된 outbox의 제출과 무효 대상 종료를 수행한다. 부분 실패 승격 리스너는 명시 등록한다. */
    @Bean(name = DUE_ALIMTALK_OUTBOX_DISPATCH_STEP_NAME)
    Step dispatchDueAlimtalkOutboxStep(
            JobRepository jobRepository,
            @Qualifier(DUE_ALIMTALK_OUTBOX_DISPATCH_TASKLET_NAME) DueAlimtalkOutboxDispatchTasklet outboxDispatchTasklet) {
        return new StepBuilder(DUE_ALIMTALK_OUTBOX_DISPATCH_STEP_NAME, jobRepository)
                .tasklet(outboxDispatchTasklet, new ResourcelessTransactionManager())
                .listener(outboxDispatchTasklet)
                .allowStartIfComplete(true)
                .build();
    }

    @Bean(name = DUE_ALIMTALK_OUTBOX_DISPATCH_TASKLET_NAME)
    @StepScope
    DueAlimtalkOutboxDispatchTasklet dueAlimtalkOutboxDispatchTasklet(
            DueAlimtalkOutboxDispatcher dueAlimtalkOutboxDispatcher,
            @Value("#{jobParameters['targetDate']}") LocalDate targetDate,
            @Value("${alimtalk.schedule.dispatch-size:100}") int dispatchSize) {
        return new DueAlimtalkOutboxDispatchTasklet(dueAlimtalkOutboxDispatcher, targetDate, dispatchSize);
    }

    @Bean(name = DUE_ALIMTALK_USER_ID_READER_NAME)
    @StepScope
    DueAlimtalkUserIdReader dueAlimtalkUserIdReader(
            EntityManagerFactory entityManagerFactory,
            @Value("${alimtalk.schedule.user-page-size:100}") int userPageSize) {
        return new DueAlimtalkUserIdReader(entityManagerFactory, userPageSize);
    }

    @Bean(name = DUE_ALIMTALK_PROCESSOR_NAME)
    @StepScope
    DueAlimtalkProcessor dueAlimtalkProcessor(
            DueAlimtalkGenerator dueAlimtalkGenerator, @Value("#{jobParameters['targetDate']}") LocalDate targetDate) {
        return new DueAlimtalkProcessor(dueAlimtalkGenerator, targetDate);
    }

    @Bean(name = DUE_ALIMTALK_OUTBOX_WRITER_NAME)
    @StepScope
    DueAlimtalkOutboxWriter dueAlimtalkOutboxWriter(
            DueAlimtalkGenerator dueAlimtalkGenerator, @Value("#{jobParameters['targetDate']}") LocalDate targetDate) {
        return new DueAlimtalkOutboxWriter(dueAlimtalkGenerator, targetDate);
    }
}
