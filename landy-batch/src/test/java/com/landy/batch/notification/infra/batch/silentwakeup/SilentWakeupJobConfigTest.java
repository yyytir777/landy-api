package com.landy.batch.notification.infra.batch.silentwakeup;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.verify;

import java.time.LocalDate;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.batch.core.BatchStatus;
import org.springframework.batch.core.job.Job;
import org.springframework.batch.core.job.JobExecution;
import org.springframework.batch.core.job.JobInstance;
import org.springframework.batch.core.job.parameters.InvalidJobParametersException;
import org.springframework.batch.core.job.parameters.JobParameters;
import org.springframework.batch.core.job.parameters.JobParametersBuilder;
import org.springframework.batch.core.repository.JobRepository;
import org.springframework.batch.core.repository.support.ResourcelessJobRepository;
import org.springframework.batch.core.step.Step;
import org.springframework.batch.infrastructure.item.ExecutionContext;

import com.landy.batch.global.infra.batch.operations.BatchJobOutcomeListener;
import com.landy.batch.notification.implementation.device.SilentWakeupSender;

@ExtendWith(MockitoExtension.class)
class SilentWakeupJobConfigTest {

    private static final LocalDate TARGET_DATE = LocalDate.of(2026, 9, 1);

    @Mock
    private SilentWakeupSender silentWakeupSender;

    @Mock
    private BatchJobOutcomeListener outcomeListener;

    @Test
    void runsWakeupAndRecordsMessageIdAndOutcome() throws Exception {
        given(silentWakeupSender.sendWakeup(TARGET_DATE)).willReturn("message-id");
        SilentWakeupJobConfig config = new SilentWakeupJobConfig();
        JobRepository jobRepository = new ResourcelessJobRepository();
        SilentWakeupTasklet tasklet = config.silentWakeupTasklet(silentWakeupSender, TARGET_DATE);
        Step step = config.sendSilentWakeupStep(jobRepository, tasklet);
        Job job = config.silentWakeupJob(jobRepository, step, outcomeListener);
        JobParameters parameters = new JobParametersBuilder()
                .addLocalDate(SilentWakeupJobConfig.TARGET_DATE_PARAMETER, TARGET_DATE)
                .toJobParameters();
        JobInstance instance = jobRepository.createJobInstance(job.getName(), parameters);
        JobExecution execution = jobRepository.createJobExecution(instance, parameters, new ExecutionContext());

        job.execute(execution);

        assertThat(execution.getStatus()).isEqualTo(BatchStatus.COMPLETED);
        assertThat(execution.getStepExecutions())
                .singleElement()
                .satisfies(stepExecution -> assertThat(stepExecution
                                .getExecutionContext()
                                .getString(SilentWakeupTasklet.MESSAGE_ID_CONTEXT_KEY))
                        .isEqualTo("message-id"));
        verify(outcomeListener).afterJob(execution);
    }

    @Test
    void requiresOnlyIdentifyingTargetDateParameter() {
        SilentWakeupJobConfig config = new SilentWakeupJobConfig();
        JobRepository jobRepository = new ResourcelessJobRepository();
        Step step =
                config.sendSilentWakeupStep(jobRepository, new SilentWakeupTasklet(silentWakeupSender, TARGET_DATE));
        Job job = config.silentWakeupJob(jobRepository, step, outcomeListener);

        assertThatThrownBy(() -> job.getJobParametersValidator().validate(new JobParameters()))
                .isInstanceOf(InvalidJobParametersException.class);
    }
}
