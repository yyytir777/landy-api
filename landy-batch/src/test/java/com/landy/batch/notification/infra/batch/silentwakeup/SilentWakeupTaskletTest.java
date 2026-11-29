package com.landy.batch.notification.infra.batch.silentwakeup;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.willThrow;
import static org.mockito.Mockito.verify;

import java.time.LocalDate;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.batch.core.job.JobExecution;
import org.springframework.batch.core.job.JobInstance;
import org.springframework.batch.core.job.parameters.JobParameters;
import org.springframework.batch.core.step.StepContribution;
import org.springframework.batch.core.step.StepExecution;
import org.springframework.batch.infrastructure.repeat.RepeatStatus;

import com.landy.batch.notification.implementation.device.SilentWakeupSender;

@ExtendWith(MockitoExtension.class)
class SilentWakeupTaskletTest {

    private static final LocalDate TARGET_DATE = LocalDate.of(2026, 9, 1);

    @Mock
    private SilentWakeupSender silentWakeupSender;

    @Test
    void sendsTargetDateAndStoresAcceptedMessageId() {
        given(silentWakeupSender.sendWakeup(TARGET_DATE)).willReturn("message-id");
        SilentWakeupTasklet tasklet = new SilentWakeupTasklet(silentWakeupSender, TARGET_DATE);
        JobExecution jobExecution = jobExecution();
        StepContribution contribution = contribution(jobExecution);

        RepeatStatus result = tasklet.execute(contribution, null);

        assertThat(result).isEqualTo(RepeatStatus.FINISHED);
        assertThat(contribution
                        .getStepExecution()
                        .getExecutionContext()
                        .getString(SilentWakeupTasklet.MESSAGE_ID_CONTEXT_KEY))
                .isEqualTo("message-id");
        verify(silentWakeupSender).sendWakeup(TARGET_DATE);
    }

    @Test
    void propagatesSendFailureSoBatchCanRestartTheSameJobInstance() {
        RuntimeException failure = new IllegalStateException("fcm unavailable");
        willThrow(failure).given(silentWakeupSender).sendWakeup(TARGET_DATE);
        SilentWakeupTasklet tasklet = new SilentWakeupTasklet(silentWakeupSender, TARGET_DATE);

        assertThatThrownBy(() -> tasklet.execute(contribution(jobExecution()), null))
                .isSameAs(failure);
    }

    @Test
    void rejectsBlankAcceptedMessageId() {
        given(silentWakeupSender.sendWakeup(TARGET_DATE)).willReturn(" ");
        SilentWakeupTasklet tasklet = new SilentWakeupTasklet(silentWakeupSender, TARGET_DATE);

        assertThatThrownBy(() -> tasklet.execute(contribution(jobExecution()), null))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining(TARGET_DATE.toString());
    }

    private StepContribution contribution(JobExecution jobExecution) {
        return new StepContribution(
                new StepExecution(1L, SilentWakeupJobConfig.SILENT_WAKEUP_SEND_STEP_NAME, jobExecution));
    }

    private JobExecution jobExecution() {
        return new JobExecution(
                7L, new JobInstance(3L, SilentWakeupJobConfig.SILENT_WAKEUP_JOB_NAME), new JobParameters());
    }
}
