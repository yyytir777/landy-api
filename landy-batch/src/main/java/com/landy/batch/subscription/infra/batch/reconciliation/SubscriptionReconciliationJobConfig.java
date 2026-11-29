package com.landy.batch.subscription.infra.batch.reconciliation;

import static com.landy.batch.subscription.infra.batch.reconciliation.SubscriptionReconciliationJobLauncher.WINDOW_START_PARAMETER;
import static com.landy.batch.subscription.infra.batch.reconciliation.SubscriptionReconciliationReader.SUBSCRIPTION_RECONCILIATION_READER_NAME;
import static com.landy.batch.subscription.infra.batch.reconciliation.SubscriptionReconciliationWriter.SUBSCRIPTION_RECONCILIATION_WRITER_NAME;

import java.time.Clock;
import java.time.Duration;

import org.springframework.batch.core.configuration.annotation.StepScope;
import org.springframework.batch.core.job.Job;
import org.springframework.batch.core.job.builder.JobBuilder;
import org.springframework.batch.core.job.builder.JobFlowBuilder;
import org.springframework.batch.core.job.parameters.DefaultJobParametersValidator;
import org.springframework.batch.core.repository.JobRepository;
import org.springframework.batch.core.step.Step;
import org.springframework.batch.core.step.builder.StepBuilder;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import com.landy.batch.global.domain.batch.BatchStepMetadata;
import com.landy.batch.global.infra.batch.operations.BatchJobOutcomeListener;
import com.landy.batch.subscription.application.SubscriptionReconciliationService;

@Configuration(proxyBeanMethods = false)
public class SubscriptionReconciliationJobConfig {

    public static final String SUBSCRIPTION_RECONCILIATION_JOB_NAME = "subscriptionReconciliationJob";
    public static final String SUBSCRIPTION_RECONCILIATION_STEP_NAME =
            BatchStepMetadata.SUBSCRIPTION_RECONCILIATION_STEP_NAME;

    @Bean(name = SUBSCRIPTION_RECONCILIATION_JOB_NAME)
    Job subscriptionReconciliationJob(
            JobRepository jobRepository,
            @Qualifier(SUBSCRIPTION_RECONCILIATION_STEP_NAME) Step reconciliationStep,
            BatchJobOutcomeListener globalOutcomeLoggingListener) {
        JobFlowBuilder flow = new JobBuilder(SUBSCRIPTION_RECONCILIATION_JOB_NAME, jobRepository)
                .validator(new DefaultJobParametersValidator(new String[] {WINDOW_START_PARAMETER}, new String[0]))
                .listener(globalOutcomeLoggingListener)
                .flow(reconciliationStep);
        flow.from(reconciliationStep).on("COMPLETED").end();
        flow.from(reconciliationStep).on("*").fail();
        return flow.end().build();
    }

    @Bean(name = SUBSCRIPTION_RECONCILIATION_STEP_NAME)
    Step reconcileSubscriptionsStep(
            JobRepository jobRepository,
            @Qualifier(SUBSCRIPTION_RECONCILIATION_READER_NAME) SubscriptionReconciliationReader targetReader,
            @Qualifier(SUBSCRIPTION_RECONCILIATION_WRITER_NAME) SubscriptionReconciliationWriter reconciliationWriter) {
        // 조회를 미리 모으면 사용자별 60초 외부 호출이 runtime 상한 뒤에도 계속 이어진다. 한 명 처리 뒤 다음 read에서
        // 마감·interrupt를 확인하도록 chunk는 고정한다.
        return new StepBuilder(SUBSCRIPTION_RECONCILIATION_STEP_NAME, jobRepository)
                .<Long, Long>chunk(1)
                .reader(targetReader)
                .writer(reconciliationWriter)
                .allowStartIfComplete(true)
                .build();
    }

    @Bean(name = SUBSCRIPTION_RECONCILIATION_READER_NAME)
    @StepScope
    SubscriptionReconciliationReader subscriptionReconciliationReader(
            SubscriptionReconciliationService reconciliationService,
            Clock clock,
            @Value("${subscription.reconciliation.max-users-per-run:60}") int maxUsers,
            @Value("${subscription.reconciliation.max-runtime:2m}") Duration maxRuntime) {
        return new SubscriptionReconciliationReader(reconciliationService, clock, maxUsers, maxRuntime);
    }

    @Bean(name = SUBSCRIPTION_RECONCILIATION_WRITER_NAME)
    @StepScope
    SubscriptionReconciliationWriter subscriptionReconciliationWriter(
            SubscriptionReconciliationService reconciliationService) {
        return new SubscriptionReconciliationWriter(reconciliationService);
    }
}
