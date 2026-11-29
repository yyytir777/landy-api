package com.landy.batch.maintenance.infra.batch.requestexpiry;

import java.time.Clock;

import javax.sql.DataSource;

import org.springframework.batch.core.configuration.annotation.StepScope;
import org.springframework.batch.core.job.Job;
import org.springframework.batch.core.job.builder.JobBuilder;
import org.springframework.batch.core.job.parameters.DefaultJobParametersValidator;
import org.springframework.batch.core.job.parameters.JobParametersValidator;
import org.springframework.batch.core.repository.JobRepository;
import org.springframework.batch.core.step.Step;
import org.springframework.batch.core.step.builder.StepBuilder;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.support.JdbcTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.interceptor.DefaultTransactionAttribute;

import com.landy.batch.global.domain.batch.BatchStepMetadata;
import com.landy.batch.global.infra.batch.launch.DateBasedBatchJobLauncher;
import com.landy.batch.global.infra.batch.operations.BatchJobOutcomeListener;
import com.landy.batch.maintenance.implementation.MaintenanceExpiryProcessor;
import com.landy.batch.maintenance.infra.batch.MaintenanceSweepTasklet;

/**
 * 집수리 요청 만료를 독립된 일일 Job으로 등록한다. targetDate는 실행 식별자이며 처리 기준은 실제 Step 시작 시각이다.
 * 실패 재시작은 새 기준시각으로 미완료 항목을 다시 훑고 이미 커밋된 작업은 반복하지 않는다.
 */
@Configuration(proxyBeanMethods = false)
public class MaintenanceRequestExpiryJobConfig {

    // 처리 정의가 의미 있게 바뀌면 DateBasedBatchJobLauncher의 jobVersion을 올린다.
    public static final String MAINTENANCE_REQUEST_EXPIRY_JOB_NAME = "maintenanceRequestExpiryJob";
    public static final String MAINTENANCE_REQUEST_EXPIRY_STEP_NAME =
            BatchStepMetadata.MAINTENANCE_REQUEST_EXPIRY_STEP_NAME;
    public static final String MAINTENANCE_REQUEST_EXPIRY_TASKLET_NAME = "maintenanceRequestExpiryTasklet";

    private static final JobParametersValidator TARGET_DATE_VALIDATOR = new DefaultJobParametersValidator(
            new String[] {DateBasedBatchJobLauncher.TARGET_DATE_PARAMETER}, new String[0]);

    /** 다른 집수리 작업의 성공 여부와 분리해 실행 이력과 재시작 대상을 남긴다. */
    @Bean(name = MAINTENANCE_REQUEST_EXPIRY_JOB_NAME)
    Job maintenanceRequestExpiryJob(
            JobRepository jobRepository,
            @Qualifier(MAINTENANCE_REQUEST_EXPIRY_STEP_NAME) Step maintenanceStep,
            BatchJobOutcomeListener globalOutcomeLoggingListener) {
        return new JobBuilder(MAINTENANCE_REQUEST_EXPIRY_JOB_NAME, jobRepository)
                .validator(TARGET_DATE_VALIDATOR)
                .listener(globalOutcomeLoggingListener)
                .start(maintenanceStep)
                .build();
    }

    /** 항목별 실제 DB 트랜잭션과 외부 I/O 경계를 유지하고 Batch 메타데이터만 반복 단위로 기록한다. */
    @Bean(name = MAINTENANCE_REQUEST_EXPIRY_STEP_NAME)
    Step expireMaintenanceRequestsStep(
            JobRepository jobRepository,
            @Qualifier(MAINTENANCE_REQUEST_EXPIRY_TASKLET_NAME) MaintenanceSweepTasklet maintenanceTasklet,
            DataSource dataSource) {
        // NOT_SUPPORTED는 DB 트랜잭션을 열지 않는다. JDBC manager는 반복 사이에도 자원을 남기지 않으며 suspend를 지원한다.
        return new StepBuilder(MAINTENANCE_REQUEST_EXPIRY_STEP_NAME, jobRepository)
                .tasklet(maintenanceTasklet, new JdbcTransactionManager(dataSource))
                .transactionAttribute(new DefaultTransactionAttribute(TransactionDefinition.PROPAGATION_NOT_SUPPORTED))
                .allowStartIfComplete(true)
                .build();
    }

    /** 각 Step 실행에 별도 cursor와 시각을 두며 기본 최대 1,000개를 처리한다. */
    @Bean(name = MAINTENANCE_REQUEST_EXPIRY_TASKLET_NAME)
    @StepScope
    MaintenanceSweepTasklet maintenanceRequestExpiryTasklet(
            MaintenanceExpiryProcessor maintenanceExpiryProcessor,
            Clock clock,
            @Value("${maintenance.expiry.page-size:50}") int pageSize,
            @Value("${maintenance.expiry.max-pages-per-run:20}") int maxPagesPerRun) {
        return new MaintenanceSweepTasklet(
                maintenanceExpiryProcessor::expireBatch,
                "집수리 요청 만료",
                "maintenance.expiry",
                clock,
                pageSize,
                maxPagesPerRun);
    }
}
