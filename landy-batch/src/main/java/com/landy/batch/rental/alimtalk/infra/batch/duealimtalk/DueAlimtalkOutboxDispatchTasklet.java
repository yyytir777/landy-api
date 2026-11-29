package com.landy.batch.rental.alimtalk.infra.batch.duealimtalk;

import static com.landy.batch.rental.alimtalk.infra.batch.duealimtalk.DueAlimtalkJobConfig.DUE_ALIMTALK_GENERATION_STEP_NAME;
import static com.landy.batch.rental.alimtalk.infra.batch.duealimtalk.DueAlimtalkOutboxWriter.COMPLETED_WITH_USER_FAILURES;

import java.time.LocalDate;

import org.springframework.batch.core.ExitStatus;
import org.springframework.batch.core.listener.StepExecutionListener;
import org.springframework.batch.core.scope.context.ChunkContext;
import org.springframework.batch.core.step.StepContribution;
import org.springframework.batch.core.step.StepExecution;
import org.springframework.batch.core.step.tasklet.Tasklet;
import org.springframework.batch.infrastructure.repeat.RepeatStatus;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

import com.landy.batch.rental.alimtalk.application.DueAlimtalkOutboxDispatcher;
import com.landy.batch.rental.alimtalk.application.dto.DueAlimtalkDispatchResult;

/** READY outbox의 제출과 무효 대상 종료를 수행하고, 생성·발송 실패를 Job 결과에 전달한다. */
@Slf4j
@RequiredArgsConstructor
public class DueAlimtalkOutboxDispatchTasklet implements Tasklet, StepExecutionListener {

    public static final String DUE_ALIMTALK_OUTBOX_DISPATCH_TASKLET_NAME = "dueAlimtalkOutboxDispatchTasklet";
    static final String COMPLETED_WITH_DISPATCH_FAILURES = "COMPLETED_WITH_DISPATCH_FAILURES";

    private final DueAlimtalkOutboxDispatcher dueAlimtalkOutboxDispatcher;
    private final LocalDate targetDate;
    private final int dispatchSize;

    @Override
    public RepeatStatus execute(StepContribution contribution, ChunkContext chunkContext) {
        DueAlimtalkDispatchResult result =
                dueAlimtalkOutboxDispatcher.dispatchReadyUntilDrained(targetDate, dispatchSize);
        contribution.incrementWriteCount(result.processed());
        log.info(
                "납부일 알림톡 발송 Step 종료: date={}, accepted={}, failed={}, skipped={}",
                targetDate,
                result.accepted(),
                result.failed(),
                result.skipped());
        if (result.hasFailures()) {
            contribution.setExitStatus(new ExitStatus(
                    COMPLETED_WITH_DISPATCH_FAILURES,
                    "accepted=" + result.accepted() + ", dispatchFailures=" + result.failed() + ", skipped="
                            + result.skipped()));
        }
        return RepeatStatus.FINISHED;
    }

    @Override
    public ExitStatus afterStep(StepExecution stepExecution) {
        return stepExecution.getJobExecution().getStepExecutions().stream()
                .filter(step -> DUE_ALIMTALK_GENERATION_STEP_NAME.equals(step.getStepName()))
                .reduce((first, second) -> second)
                .map(StepExecution::getExitStatus)
                .filter(exitStatus -> COMPLETED_WITH_USER_FAILURES.equals(exitStatus.getExitCode()))
                .orElse(null);
    }
}
