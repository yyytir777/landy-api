package com.landy.batch.notification.infra.batch.dailydispatchaudit;

import static com.landy.batch.notification.infra.batch.dailydispatchaudit.DailyDispatchAuditTasklet.DAILY_DISPATCH_AUDIT_TASKLET_NAME;

import java.time.Clock;
import java.time.Duration;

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
import com.landy.batch.notification.implementation.send.NotificationOutboxAudit;
import com.landy.batch.rental.alimtalk.implementation.AlimtalkOutboxAudit;

/**
 * 발송 창이 모두 닫힌 뒤 남은 미해결 발송을 한 번 판정하는 Job이다.
 *
 * <p>Step 하나짜리라 분기가 없다. 그럼에도 {@code flow}로 쓰는 이유는 다른 Job과 전이 규칙을 같은 모양으로
 * 두기 위해서다. 점검 결과가 이상이면 Job을 실패로 남겨 운영 알림까지 올린다.
 *
 * <p>{@code targetDate}를 받는 이유는 실행 식별자와 어드민 날짜 지정 재실행을 다른 Job과 같은 틀에 두기
 * 위해서다. 점검 자체는 "지금 남아 있는 것"을 보므로 날짜에 따라 결과가 달라지지 않는다.
 */
@Configuration(proxyBeanMethods = false)
public class DailyDispatchAuditJobConfig {

    // 이 Job의 정의를 의미 있게 바꾸면 DateBasedBatchJobLauncher의 LAUNCH_SPECS에서 버전을 올린다.
    public static final String DAILY_DISPATCH_AUDIT_JOB_NAME = "dailyDispatchAuditJob";
    public static final String DAILY_DISPATCH_AUDIT_STEP_NAME = BatchStepMetadata.DAILY_DISPATCH_AUDIT_STEP_NAME;

    private static final String COMPLETED_EXIT_CODE = ExitStatus.COMPLETED.getExitCode();

    private static final JobParametersValidator TARGET_DATE_VALIDATOR = new DefaultJobParametersValidator(
            new String[] {DateBasedBatchJobLauncher.TARGET_DATE_PARAMETER}, new String[0]);

    @Bean(name = DAILY_DISPATCH_AUDIT_JOB_NAME)
    Job dailyDispatchAuditJob(
            JobRepository jobRepository,
            @Qualifier(DAILY_DISPATCH_AUDIT_STEP_NAME) Step dispatchAuditStep,
            BatchJobOutcomeListener globalOutcomeLoggingListener) {
        JobFlowBuilder flow = new JobBuilder(DAILY_DISPATCH_AUDIT_JOB_NAME, jobRepository)
                .validator(TARGET_DATE_VALIDATOR)
                .listener(globalOutcomeLoggingListener)
                .flow(dispatchAuditStep);
        // FlowBuilder는 호출할 때마다 자기 자신을 변경한다. 반환값을 쓰지 않는 것이 정상이다.
        flow.from(dispatchAuditStep).on(COMPLETED_EXIT_CODE).end();
        flow.from(dispatchAuditStep).on("*").fail();
        return flow.end().build();
    }

    @Bean(name = DAILY_DISPATCH_AUDIT_STEP_NAME)
    Step auditUnresolvedDispatchStep(
            JobRepository jobRepository,
            @Qualifier(DAILY_DISPATCH_AUDIT_TASKLET_NAME) DailyDispatchAuditTasklet dispatchAuditTasklet) {
        return new StepBuilder(DAILY_DISPATCH_AUDIT_STEP_NAME, jobRepository)
                .tasklet(dispatchAuditTasklet, new ResourcelessTransactionManager())
                .allowStartIfComplete(true)
                .build();
    }

    @Bean(name = DAILY_DISPATCH_AUDIT_TASKLET_NAME)
    @StepScope
    DailyDispatchAuditTasklet dailyDispatchAuditTasklet(
            NotificationOutboxAudit notificationOutboxAudit,
            AlimtalkOutboxAudit alimtalkOutboxAudit,
            Clock clock,
            @Value("${batch.dispatch-audit.stale-after:30m}") Duration staleAfter) {
        if (staleAfter.isNegative() || staleAfter.isZero()) {
            throw new IllegalArgumentException("batch.dispatch-audit.stale-after는 양수여야 합니다.");
        }
        return new DailyDispatchAuditTasklet(notificationOutboxAudit, alimtalkOutboxAudit, clock, staleAfter);
    }
}
