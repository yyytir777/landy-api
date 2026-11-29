package com.landy.batch.maintenance.infra.batch.requestexpiry;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;

import javax.sql.DataSource;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.batch.core.job.Job;
import org.springframework.batch.core.job.parameters.InvalidJobParametersException;
import org.springframework.batch.core.job.parameters.JobParameters;
import org.springframework.batch.core.repository.JobRepository;
import org.springframework.batch.core.repository.support.ResourcelessJobRepository;
import org.springframework.batch.core.step.Step;

import com.landy.batch.global.infra.batch.operations.BatchJobOutcomeListener;
import com.landy.batch.maintenance.implementation.MaintenanceExpiryProcessor;
import com.landy.batch.maintenance.infra.batch.MaintenanceSweepTasklet;

@ExtendWith(MockitoExtension.class)
class MaintenanceRequestExpiryJobConfigTest {

    private static final Clock CLOCK = Clock.fixed(Instant.parse("2026-09-30T19:00:00Z"), ZoneId.of("Asia/Seoul"));

    @Mock
    private MaintenanceExpiryProcessor maintenanceExpiryProcessor;

    @Mock
    private BatchJobOutcomeListener outcomeListener;

    @Mock
    private DataSource dataSource;

    @Test
    void requiresTargetDateOnlyForJobIdentity() {
        MaintenanceRequestExpiryJobConfig config = new MaintenanceRequestExpiryJobConfig();
        JobRepository repository = new ResourcelessJobRepository();
        MaintenanceSweepTasklet tasklet =
                config.maintenanceRequestExpiryTasklet(maintenanceExpiryProcessor, CLOCK, 50, 20);
        Step step = config.expireMaintenanceRequestsStep(repository, tasklet, dataSource);
        Job job = config.maintenanceRequestExpiryJob(repository, step, outcomeListener);

        assertThatThrownBy(() -> job.getJobParametersValidator().validate(new JobParameters()))
                .isInstanceOf(InvalidJobParametersException.class);
    }
}
