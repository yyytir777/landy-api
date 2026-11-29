package com.landy.batch.global.config;

import static com.landy.batch.global.config.BatchSchedulingConfig.BATCH_SCHEDULE_SYNC_TASK_SCHEDULER;
import static com.landy.batch.global.config.BatchSchedulingConfig.BATCH_TRIGGER_TASK_SCHEDULER;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;

import java.time.Clock;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.autoconfigure.task.TaskSchedulingAutoConfiguration;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.scheduling.TaskScheduler;
import org.springframework.scheduling.annotation.ScheduledAnnotationBeanPostProcessor;

import io.micrometer.observation.ObservationRegistry;

import com.landy.batch.global.infra.batch.schedule.BatchScheduleReader;
import com.landy.batch.global.infra.batch.schedule.BatchScheduleSyncScheduler;
import com.landy.batch.global.infra.batch.schedule.BatchTriggerScheduler;
import com.landy.batch.global.logging.ScheduledFailureRecorder;

class BatchSchedulingConfigTest {

    private final ApplicationContextRunner contextRunner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(TaskSchedulingAutoConfiguration.class))
            .withUserConfiguration(BatchSchedulingConfig.class, BatchScheduleSyncScheduler.class)
            .withPropertyValues("batch.operations.schedule-sync-delay=1h");

    @Test
    void synchronizesSchedulesOnItsDedicatedSchedulerWithoutDefaultScheduler() {
        CountDownLatch synchronizedSchedules = new CountDownLatch(1);
        AtomicReference<String> synchronizationThread = new AtomicReference<>();
        BatchTriggerScheduler triggerScheduler = mock(BatchTriggerScheduler.class);
        ScheduledFailureRecorder failureRecorder = mock(ScheduledFailureRecorder.class);
        doAnswer(invocation -> {
                    synchronizationThread.set(Thread.currentThread().getName());
                    synchronizedSchedules.countDown();
                    return null;
                })
                .when(triggerScheduler)
                .synchronize();

        contextRunner
                .withBean(BatchTriggerScheduler.class, () -> triggerScheduler)
                .withBean(ScheduledFailureRecorder.class, () -> failureRecorder)
                .withBean(ObservationRegistry.class, ObservationRegistry::create)
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context).doesNotHaveBean("taskScheduler");
                    assertThat(context.getBeansOfType(TaskScheduler.class))
                            .containsOnlyKeys(BATCH_TRIGGER_TASK_SCHEDULER, BATCH_SCHEDULE_SYNC_TASK_SCHEDULER);
                    assertThat(context).doesNotHaveBean(ScheduledAnnotationBeanPostProcessor.class);

                    assertThat(synchronizedSchedules.await(5, TimeUnit.SECONDS))
                            .as("어노테이션 처리기 없이 기동 직후 전용 scheduler에서 동기화해야 한다")
                            .isTrue();
                    assertThat(synchronizationThread.get()).startsWith("batch-schedule-sync-");
                    verifyNoInteractions(failureRecorder);
                });
    }

    @Test
    void startsAfterTriggerInitializationAndStopsWithContext() {
        CountDownLatch schedulesReadTwice = new CountDownLatch(2);
        AtomicReference<BatchTriggerScheduler> triggerScheduler = new AtomicReference<>();
        AtomicReference<BatchScheduleSyncScheduler> syncScheduler = new AtomicReference<>();
        BatchScheduleReader scheduleReader = mock(BatchScheduleReader.class);
        given(scheduleReader.readAll()).willAnswer(invocation -> {
            schedulesReadTwice.countDown();
            return Optional.of(Map.of());
        });

        contextRunner
                .withUserConfiguration(BatchTriggerScheduler.class)
                .withBean(BatchScheduleReader.class, () -> scheduleReader)
                .withBean(Clock.class, Clock::systemUTC)
                .withBean(ScheduledFailureRecorder.class, () -> mock(ScheduledFailureRecorder.class))
                .withBean(ObservationRegistry.class, ObservationRegistry::create)
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    triggerScheduler.set(context.getBean(BatchTriggerScheduler.class));
                    syncScheduler.set(context.getBean(BatchScheduleSyncScheduler.class));
                    String triggerBeanName = context.getBeanNamesForType(BatchTriggerScheduler.class)[0];
                    String syncBeanName = context.getBeanNamesForType(BatchScheduleSyncScheduler.class)[0];

                    assertThat(context.getBeanFactory().getDependenciesForBean(syncBeanName))
                            .as("trigger 초기 등록 뒤 sync를 시작하고 종료는 역순으로 수행한다")
                            .contains(triggerBeanName, BATCH_SCHEDULE_SYNC_TASK_SCHEDULER);
                    assertThat(schedulesReadTwice.await(5, TimeUnit.SECONDS))
                            .as("초기 등록과 첫 주기 동기화가 모두 실행되어야 한다")
                            .isTrue();
                    assertThat(triggerScheduler.get().isRunning()).isTrue();
                    assertThat(syncScheduler.get().isRunning()).isTrue();
                });

        assertThat(syncScheduler.get().isRunning()).isFalse();
        assertThat(triggerScheduler.get().isRunning()).isFalse();
    }
}
