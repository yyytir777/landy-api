package com.landy.batch.global.infra.batch.schedule;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

import java.time.Duration;
import java.util.concurrent.ScheduledFuture;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.slf4j.MDC;
import org.springframework.core.task.TaskRejectedException;
import org.springframework.scheduling.TaskScheduler;

import io.micrometer.core.instrument.observation.DefaultMeterObservationHandler;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import io.micrometer.observation.ObservationRegistry;

import com.landy.batch.global.logging.ScheduledFailureRecorder;
import com.landy.core.global.logging.LogContext;

@ExtendWith(MockitoExtension.class)
class BatchScheduleSyncSchedulerTest {

    @Mock
    private BatchTriggerScheduler batchTriggerScheduler;

    @Mock
    private TaskScheduler batchScheduleSyncTaskScheduler;

    @Mock
    private ScheduledFuture<?> synchronizationFuture;

    private final ObservationRegistry observationRegistry = ObservationRegistry.create();

    @AfterEach
    void clearMdc() {
        MDC.clear();
    }

    @ParameterizedTest
    @CsvSource({"1m, 60", "PT1M, 60", "60000, 60", "1m30s, 90", "1m 30s, 90"})
    void startsOnlyOneImmediateFixedDelayTaskWithExistingDurationFormats(String delay, long expectedSeconds) {
        Duration expectedDelay = Duration.ofSeconds(expectedSeconds);
        given(batchScheduleSyncTaskScheduler.scheduleWithFixedDelay(any(Runnable.class), eq(expectedDelay)))
                .willAnswer(invocation -> synchronizationFuture);
        BatchScheduleSyncScheduler scheduler = scheduler(delay);

        scheduler.start();
        scheduler.start();

        assertThat(scheduler.isRunning()).isTrue();
        verify(batchScheduleSyncTaskScheduler).scheduleWithFixedDelay(any(Runnable.class), eq(expectedDelay));
    }

    @Test
    void cancelsWithoutInterruptingAndAllowsRestart() {
        given(batchScheduleSyncTaskScheduler.scheduleWithFixedDelay(any(Runnable.class), eq(Duration.ofMinutes(1))))
                .willAnswer(invocation -> synchronizationFuture);
        BatchScheduleSyncScheduler scheduler = scheduler("1m");

        scheduler.stop();
        scheduler.start();
        scheduler.stop();
        scheduler.stop();

        assertThat(scheduler.isRunning()).isFalse();
        verify(synchronizationFuture).cancel(false);

        scheduler.start();

        assertThat(scheduler.isRunning()).isTrue();
        verify(batchScheduleSyncTaskScheduler, times(2))
                .scheduleWithFixedDelay(any(Runnable.class), eq(Duration.ofMinutes(1)));
    }

    @Test
    void failedRegistrationDoesNotLeaveLifecycleRunning() {
        given(batchScheduleSyncTaskScheduler.scheduleWithFixedDelay(any(Runnable.class), eq(Duration.ofMinutes(1))))
                .willThrow(new TaskRejectedException("scheduler stopped"))
                .willAnswer(invocation -> synchronizationFuture);
        BatchScheduleSyncScheduler scheduler = scheduler("1m");

        assertThatThrownBy(scheduler::start).isInstanceOf(TaskRejectedException.class);
        assertThat(scheduler.isRunning()).isFalse();

        scheduler.start();

        assertThat(scheduler.isRunning()).isTrue();
    }

    @ParameterizedTest
    @ValueSource(strings = {"0", "-1m"})
    void rejectsNonPositiveDelay(String delay) {
        assertThatIllegalArgumentException()
                .isThrownBy(() -> scheduler(delay))
                .withMessage("배치 예약 동기화 주기는 0보다 커야 합니다.");
    }

    @Test
    void recordsFailureAndNextSuccessWithExistingScheduledMetricsAndClearsMdc() {
        SimpleMeterRegistry meterRegistry = new SimpleMeterRegistry();
        observationRegistry.observationConfig().observationHandler(new DefaultMeterObservationHandler(meterRegistry));
        given(batchScheduleSyncTaskScheduler.scheduleWithFixedDelay(any(Runnable.class), eq(Duration.ofMinutes(1))))
                .willAnswer(invocation -> synchronizationFuture);
        IllegalStateException synchronizationFailure = new IllegalStateException("DB unavailable");
        doAnswer(invocation -> {
                    assertThat(MDC.get(LogContext.TRACE_ID)).startsWith("batch-schedule-sync-");
                    throw synchronizationFailure;
                })
                .doAnswer(invocation -> {
                    assertThat(MDC.get(LogContext.TRACE_ID)).startsWith("batch-schedule-sync-");
                    return null;
                })
                .when(batchTriggerScheduler)
                .synchronize();
        BatchScheduleSyncScheduler scheduler = scheduler("1m");
        scheduler.start();
        ArgumentCaptor<Runnable> synchronizationTask = ArgumentCaptor.forClass(Runnable.class);
        verify(batchScheduleSyncTaskScheduler)
                .scheduleWithFixedDelay(synchronizationTask.capture(), eq(Duration.ofMinutes(1)));

        assertThatCode(synchronizationTask.getValue()::run).doesNotThrowAnyException();
        assertThat(MDC.getCopyOfContextMap()).isNull();
        assertThatCode(synchronizationTask.getValue()::run).doesNotThrowAnyException();
        assertThat(MDC.getCopyOfContextMap()).isNull();

        verify(batchTriggerScheduler, times(2)).synchronize();
        assertThat(meterRegistry
                        .get("tasks.scheduled.execution")
                        .tag("code.function", "synchronizeSchedules")
                        .tag("code.namespace", BatchScheduleSyncScheduler.class.getName())
                        .tag("outcome", "ERROR")
                        .tag("exception", "IllegalStateException")
                        .timer()
                        .count())
                .isEqualTo(1);
        assertThat(meterRegistry
                        .get("tasks.scheduled.execution")
                        .tag("outcome", "SUCCESS")
                        .timer()
                        .count())
                .isEqualTo(1);
        meterRegistry.close();
    }

    private BatchScheduleSyncScheduler scheduler(String delay) {
        return new BatchScheduleSyncScheduler(
                batchTriggerScheduler,
                new ScheduledFailureRecorder(observationRegistry),
                batchScheduleSyncTaskScheduler,
                observationRegistry,
                delay);
    }
}
