package com.landy.batch.global.infra.batch.operations;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.batch.core.BatchStatus;
import org.springframework.batch.core.ExitStatus;
import org.springframework.batch.core.job.JobExecution;
import org.springframework.batch.core.job.JobInstance;
import org.springframework.batch.core.job.parameters.JobParameters;
import org.springframework.batch.core.step.StepExecution;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

import io.micrometer.core.instrument.simple.SimpleMeterRegistry;

@ExtendWith(OutputCaptureExtension.class)
class BatchJobOutcomeListenerTest {

    @Test
    void recordsCompletedAndFailedExecutionsByJobName() {
        SimpleMeterRegistry meterRegistry = new SimpleMeterRegistry();
        BatchJobOutcomeListener listener = new BatchJobOutcomeListener(meterRegistry);

        listener.afterJob(execution(1L, BatchStatus.COMPLETED));
        listener.afterJob(execution(2L, BatchStatus.FAILED));

        assertThat(meterRegistry
                        .get("batch.job.execution")
                        .tag("job", "testJob")
                        .tag("result", "completed")
                        .counter()
                        .count())
                .isEqualTo(1);
        assertThat(meterRegistry
                        .get("batch.job.execution")
                        .tag("job", "testJob")
                        .tag("result", "failed")
                        .counter()
                        .count())
                .isEqualTo(1);
    }

    @Test
    void logsFailedExecutionAtErrorLevelSoSentryPicksItUp(CapturedOutput output) {
        BatchJobOutcomeListener listener = new BatchJobOutcomeListener(new SimpleMeterRegistry());

        listener.afterJob(execution(3L, BatchStatus.FAILED));

        assertThat(output.getOut())
                .contains("ERROR")
                .contains("Batch 실행 비정상 종료")
                .contains("executionId=3");
    }

    @Test
    void logsStoppedExecutionAtWarnLevel(CapturedOutput output) {
        BatchJobOutcomeListener listener = new BatchJobOutcomeListener(new SimpleMeterRegistry());

        listener.afterJob(execution(4L, BatchStatus.STOPPED));

        assertThat(output.getOut()).contains("WARN").contains("executionId=4");
        assertThat(output.getOut()).doesNotContain("ERROR");
    }

    @Test
    void includesPartialFailureCountsWhenFlowOnlyMarksJobFailed(CapturedOutput output) {
        BatchJobOutcomeListener listener = new BatchJobOutcomeListener(new SimpleMeterRegistry());
        JobExecution execution = execution(5L, BatchStatus.FAILED);
        execution.setExitStatus(ExitStatus.FAILED);
        StepExecution generation = new StepExecution(1L, "generateOutboxStep", execution);
        generation.setStatus(BatchStatus.COMPLETED);
        generation.setExitStatus(new ExitStatus("COMPLETED_WITH_ITEM_FAILURES", "created=7, failed=3"));
        execution.addStepExecution(generation);

        listener.afterJob(execution);

        assertThat(output.getOut())
                .contains("ERROR")
                .contains("executionId=5")
                .contains("generateOutboxStep")
                .contains("COMPLETED_WITH_ITEM_FAILURES")
                .contains("created=7, failed=3");
    }

    private JobExecution execution(long executionId, BatchStatus status) {
        JobExecution execution = new JobExecution(executionId, new JobInstance(10L, "testJob"), new JobParameters());
        execution.setStatus(status);
        return execution;
    }
}
