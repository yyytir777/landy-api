package com.landy.batch.notification.infra.batch.silentwakeup;

import static com.landy.batch.notification.infra.batch.silentwakeup.SilentWakeupTasklet.SILENT_WAKEUP_TASKLET_NAME;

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
import com.landy.batch.notification.implementation.device.SilentWakeupSender;

/** 날짜별 silent wakeup을 한 번 실행하는 Tasklet Job을 구성한다. */
@Configuration(proxyBeanMethods = false)
public class SilentWakeupJobConfig {

    // 이 Job의 정의(Step 구성·처리 규칙)를 의미 있게 바꾸면 DateBasedBatchJobLauncher의 LAUNCH_SPECS에서
    // 버전을 올린다. 실행 이력에 jobVersion으로 남아 어느 정의로 돈 실행인지 구분된다.
    public static final String SILENT_WAKEUP_JOB_NAME = "silentWakeupJob";
    public static final String SILENT_WAKEUP_SEND_STEP_NAME = BatchStepMetadata.SILENT_WAKEUP_SEND_STEP_NAME;
    public static final String TARGET_DATE_PARAMETER = DateBasedBatchJobLauncher.TARGET_DATE_PARAMETER;

    @Bean(name = SILENT_WAKEUP_JOB_NAME)
    Job silentWakeupJob(
            JobRepository jobRepository,
            @Qualifier(SILENT_WAKEUP_SEND_STEP_NAME) Step silentWakeupSendStep,
            BatchJobOutcomeListener globalOutcomeLoggingListener) {
        return new JobBuilder(SILENT_WAKEUP_JOB_NAME, jobRepository)
                .validator(new DefaultJobParametersValidator(new String[] {TARGET_DATE_PARAMETER}, new String[0]))
                .listener(globalOutcomeLoggingListener)
                .start(silentWakeupSendStep)
                .build();
    }

    @Bean(name = SILENT_WAKEUP_SEND_STEP_NAME)
    Step sendSilentWakeupStep(
            JobRepository jobRepository,
            @Qualifier(SILENT_WAKEUP_TASKLET_NAME) SilentWakeupTasklet silentWakeupTasklet) {
        return new StepBuilder(SILENT_WAKEUP_SEND_STEP_NAME, jobRepository)
                .tasklet(silentWakeupTasklet, new ResourcelessTransactionManager())
                .build();
    }

    @Bean(name = SILENT_WAKEUP_TASKLET_NAME)
    @StepScope
    SilentWakeupTasklet silentWakeupTasklet(
            SilentWakeupSender silentWakeupSender, @Value("#{jobParameters['targetDate']}") LocalDate targetDate) {
        return new SilentWakeupTasklet(silentWakeupSender, targetDate);
    }
}
