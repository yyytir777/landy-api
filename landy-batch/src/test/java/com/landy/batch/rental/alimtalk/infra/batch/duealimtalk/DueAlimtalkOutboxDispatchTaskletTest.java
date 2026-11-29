package com.landy.batch.rental.alimtalk.infra.batch.duealimtalk;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.BDDMockito.given;

import java.time.LocalDate;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.batch.core.ExitStatus;
import org.springframework.batch.core.job.JobExecution;
import org.springframework.batch.core.job.JobInstance;
import org.springframework.batch.core.job.parameters.JobParameters;
import org.springframework.batch.core.step.StepContribution;
import org.springframework.batch.core.step.StepExecution;

import com.landy.batch.rental.alimtalk.application.DueAlimtalkOutboxDispatcher;
import com.landy.batch.rental.alimtalk.application.dto.DueAlimtalkDispatchResult;

@ExtendWith(MockitoExtension.class)
@DisplayName("납부일 알림톡 outbox 발송 Step")
class DueAlimtalkOutboxDispatchTaskletTest {

    private static final LocalDate TARGET_DATE = LocalDate.of(2026, 9, 5);

    @Mock
    private DueAlimtalkOutboxDispatcher dueAlimtalkOutboxDispatcher;

    @Test
    @DisplayName("설정 해제 같은 정상 제외만 있으면 실패로 만들지 않는다")
    void keepsIneligibleSkipsSeparateFromFailures() {
        given(dueAlimtalkOutboxDispatcher.dispatchReadyUntilDrained(TARGET_DATE, 100))
                .willReturn(new DueAlimtalkDispatchResult(5, 3, 0, 2));
        StepExecution step = stepExecution();
        StepContribution contribution = new StepContribution(step);

        DueAlimtalkOutboxDispatchTasklet tasklet = tasklet();
        tasklet.execute(contribution, null);

        assertThat(contribution.getWriteCount()).isEqualTo(5);
        // 남은 READY/PENDING은 여기서 판정하지 않는다. 08:30 재시작이 처리할 몫과 사람이 볼 몫이 섞인다.
        assertThat(contribution.getExitStatus().getExitCode())
                .isNotEqualTo(DueAlimtalkOutboxDispatchTasklet.COMPLETED_WITH_DISPATCH_FAILURES);
        assertThat(tasklet.afterStep(step)).isNull();
    }

    @Test
    @DisplayName("생성 실패를 발송 실패와 함께 최종 결과에 보존한다")
    void carriesGenerationFailureAlongsideDispatchFailure() {
        given(dueAlimtalkOutboxDispatcher.dispatchReadyUntilDrained(TARGET_DATE, 100))
                .willReturn(new DueAlimtalkDispatchResult(7, 6, 1, 0));
        StepExecution dispatchStep = stepExecution();
        StepExecution generationStep = new StepExecution(
                2L, DueAlimtalkJobConfig.DUE_ALIMTALK_GENERATION_STEP_NAME, dispatchStep.getJobExecution());
        generationStep.setExitStatus(
                new ExitStatus(DueAlimtalkOutboxWriter.COMPLETED_WITH_USER_FAILURES, "recordFailures=3, created=7"));
        dispatchStep.getJobExecution().addStepExecution(generationStep);
        StepContribution contribution = new StepContribution(dispatchStep);

        DueAlimtalkOutboxDispatchTasklet tasklet = tasklet();
        tasklet.execute(contribution, null);
        ExitStatus combined = contribution.getExitStatus().and(tasklet.afterStep(dispatchStep));

        assertThat(combined.getExitDescription()).contains("recordFailures=3", "dispatchFailures=1");
        assertThat(combined.getExitCode()).startsWith("COMPLETED_WITH_");
    }

    private DueAlimtalkOutboxDispatchTasklet tasklet() {
        return new DueAlimtalkOutboxDispatchTasklet(dueAlimtalkOutboxDispatcher, TARGET_DATE, 100);
    }

    private StepExecution stepExecution() {
        JobExecution jobExecution = new JobExecution(
                1L, new JobInstance(1L, DueAlimtalkJobConfig.DUE_ALIMTALK_JOB_NAME), new JobParameters());
        return new StepExecution(1L, DueAlimtalkJobConfig.DUE_ALIMTALK_OUTBOX_DISPATCH_STEP_NAME, jobExecution);
    }
}
