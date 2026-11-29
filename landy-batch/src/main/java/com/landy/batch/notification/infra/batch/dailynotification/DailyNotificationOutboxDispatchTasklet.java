package com.landy.batch.notification.infra.batch.dailynotification;

import static com.landy.batch.notification.infra.batch.dailynotification.DailyNotificationJobConfig.DAILY_NOTIFICATION_GENERATION_STEP_NAME;
import static com.landy.batch.notification.infra.batch.dailynotification.DailyNotificationOutboxWriter.COMPLETED_WITH_USER_FAILURES;

import org.springframework.batch.core.ExitStatus;
import org.springframework.batch.core.listener.StepExecutionListener;
import org.springframework.batch.core.scope.context.ChunkContext;
import org.springframework.batch.core.step.StepContribution;
import org.springframework.batch.core.step.StepExecution;
import org.springframework.batch.core.step.tasklet.Tasklet;
import org.springframework.batch.infrastructure.repeat.RepeatStatus;

import lombok.RequiredArgsConstructor;

import com.landy.batch.notification.application.send.NotificationDispatchService;
import com.landy.core.notification.application.dto.DispatchSummary;

/**
 * 생성 Step이 적재한 알림 outbox를 같은 실행 안에서 모두 발송한다.
 *
 * <p>발송 서비스가 drain될 때까지 반복하므로 한 번의 {@link RepeatStatus#FINISHED}로 끝난다. 처리 건수를 write count로
 * 올려 발송량이 Step 메타데이터에 남게 한다.
 *
 * <p>Job의 최종 상태가 발송 결과만 보고 정해지지 않도록, {@link #afterStep}이 생성 Step의 부분 실패를 exit status로
 * 이어받는다. 생성이 실패한 실행은 이 Step에 오지 않는다. 실패 Step을 다른 Step으로 보내면 ABANDONED가 되어
 * 재시작이 막히기 때문이다.
 */
@RequiredArgsConstructor
public class DailyNotificationOutboxDispatchTasklet implements Tasklet, StepExecutionListener {

    public static final String DAILY_NOTIFICATION_OUTBOX_DISPATCH_TASKLET_NAME =
            "dailyNotificationOutboxDispatchTasklet";
    static final String COMPLETED_WITH_DISPATCH_FAILURES = "COMPLETED_WITH_DISPATCH_FAILURES";

    private final NotificationDispatchService notificationDispatchService;
    private final int dispatchSize;

    @Override
    public RepeatStatus execute(StepContribution contribution, ChunkContext chunkContext) {
        DispatchSummary summary = notificationDispatchService.dispatchReadyUntilDrained(dispatchSize);
        contribution.incrementWriteCount(summary.processedCount());
        // 이번 실행이 실제로 실패시킨 건만 본다. "아직 남은 게 있다"는 여기서 판정하지 않는다.
        // 09:00에 실패한 행은 09:10이 다시 시도하라고 만든 행이라, 그걸 실패로 세면 스스로 낫는 일로
        // 운영 알림이 나간다. 잔여 판정은 발송 창이 닫힌 뒤 dailyDispatchAuditJob이 한 번만 한다.
        // exit description은 BatchJobOutcomeListener가 Sentry 이벤트에 그대로 실어 보낸다.
        if (summary.result().failed() > 0) {
            contribution.setExitStatus(new ExitStatus(
                    COMPLETED_WITH_DISPATCH_FAILURES,
                    "failedOutboxes=" + summary.result().failed()));
        }
        return RepeatStatus.FINISHED;
    }

    @Override
    public ExitStatus afterStep(StepExecution stepExecution) {
        StepExecution generation = latestGenerationStep(stepExecution);
        if (generation != null
                && COMPLETED_WITH_USER_FAILURES.equals(
                        generation.getExitStatus().getExitCode())) {
            return generation.getExitStatus();
        }
        return null;
    }

    private StepExecution latestGenerationStep(StepExecution stepExecution) {
        return stepExecution.getJobExecution().getStepExecutions().stream()
                .filter(step -> DAILY_NOTIFICATION_GENERATION_STEP_NAME.equals(step.getStepName()))
                .reduce((first, second) -> second)
                .orElse(null);
    }
}
