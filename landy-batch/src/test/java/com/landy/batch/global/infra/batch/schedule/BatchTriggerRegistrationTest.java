package com.landy.batch.global.infra.batch.schedule;

import static com.landy.batch.global.config.BatchSchedulingConfig.BATCH_TRIGGER_TASK_SCHEDULER;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.willThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ScheduledFuture;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockito.ArgumentCaptor;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.ComponentScan;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.FilterType;
import org.springframework.context.annotation.Import;
import org.springframework.scheduling.TaskScheduler;
import org.springframework.scheduling.Trigger;

import com.landy.batch.global.domain.batch.BatchScheduleKey;
import com.landy.batch.global.infra.batch.BatchOperationsContract;
import com.landy.batch.global.infra.batch.launch.DateBasedBatchJobLauncher;
import com.landy.batch.global.infra.batch.launch.ScheduledBatchTrigger;
import com.landy.batch.global.logging.ScheduledFailureRecorder;
import com.landy.batch.subscription.infra.batch.reconciliation.SubscriptionReconciliationJobLauncher;

/** enum·DB 행만 추가하고 실제 trigger provider를 빠뜨리면 기본 스케줄 전체를 등록하는 검증이 실패한다. */
class BatchTriggerRegistrationTest {

    private static final Clock CLOCK = Clock.fixed(Instant.parse("2026-09-21T16:00:00Z"), ZoneId.of("Asia/Seoul"));
    private static final LocalDate TARGET_DATE = LocalDate.of(2026, 9, 22);

    /** 실행 모듈끼리 참조하지 않으므로 키별 Job 이름은 landy-admin과 공유하는 운영 계약에서 읽는다. */
    private static final Map<String, String> SCHEDULE_JOB_NAMES = BatchOperationsContract.scheduleJobNames();

    private final ApplicationContextRunner contextRunner = new ApplicationContextRunner()
            .withUserConfiguration(TriggerConfiguration.class)
            .withPropertyValues("revenuecat.enabled=true");

    @Test
    void everyDefaultScheduleHasOneDiscoveredProviderAndRunsItsRegisteredJob() {
        contextRunner.run(context -> {
            assertThat(context).hasNotFailed();
            List<BatchScheduleKey> keys = context.getBeansOfType(BatchTriggerTaskProvider.class).values().stream()
                    .flatMap(provider -> provider.batchTriggerTasks().stream())
                    .map(BatchTriggerTask::scheduleKey)
                    .toList();
            assertThat(keys).containsExactlyInAnyOrder(BatchScheduleKey.values());

            ArgumentCaptor<Runnable> actions = ArgumentCaptor.forClass(Runnable.class);
            verify(context.getBean(TaskScheduler.class), times(BatchScheduleKey.values().length))
                    .schedule(actions.capture(), any(Trigger.class));
            actions.getAllValues().forEach(Runnable::run);

            // 관리자 화면이 키별로 보여 주는 Job 이름과 실제로 시작하는 Job이 같아야 한다.
            DateBasedBatchJobLauncher launcher = context.getBean(DateBasedBatchJobLauncher.class);
            assertThat(SCHEDULE_JOB_NAMES.keySet())
                    .containsExactlyInAnyOrderElementsOf(Arrays.stream(BatchScheduleKey.values())
                            .map(Enum::name)
                            .toList());
            SCHEDULE_JOB_NAMES.values().stream()
                    .filter(jobName -> !jobName.equals(jobNameOf(BatchScheduleKey.SUBSCRIPTION_RECONCILIATION)))
                    .distinct()
                    .forEach(jobName -> verify(launcher, times((int) keys.stream()
                                    .filter(key -> jobNameOf(key).equals(jobName))
                                    .count()))
                            .launch(jobName, TARGET_DATE));
            verify(context.getBean(SubscriptionReconciliationJobLauncher.class)).launch(CLOCK.instant());
        });
    }

    @Test
    void everyRegisteredActionRecordsLaunchFailureWithoutEscaping() {
        contextRunner.run(context -> {
            assertThat(context).hasNotFailed();
            RuntimeException failure = new IllegalStateException("launch failed");
            willThrow(failure)
                    .given(context.getBean(DateBasedBatchJobLauncher.class))
                    .launch(anyString(), any(LocalDate.class));
            willThrow(failure)
                    .given(context.getBean(SubscriptionReconciliationJobLauncher.class))
                    .launch(any(Instant.class));
            ArgumentCaptor<Runnable> actions = ArgumentCaptor.forClass(Runnable.class);
            verify(context.getBean(TaskScheduler.class), times(BatchScheduleKey.values().length))
                    .schedule(actions.capture(), any(Trigger.class));

            // 스케줄러 스레드로 예외가 올라가면 그 trigger의 다음 실행이 취소된다.
            // 모든 provider가 공통 trigger로 실패를 삼키고 기록해야 한다.
            actions.getAllValues().forEach(action -> assertThatCode(action::run).doesNotThrowAnyException());

            verify(context.getBean(ScheduledFailureRecorder.class), times(BatchScheduleKey.values().length))
                    .record(failure);
        });
    }

    @Test
    void disablingChannelTriggersKeepsAuditAndMaintenanceScheduled() {
        contextRunner
                .withPropertyValues(
                        "notification.schedule.enabled=false",
                        "alimtalk.schedule.enabled=false",
                        "jwt.refresh-cleanup.enabled=false",
                        "fcm.silent-wakeup.enabled=false",
                        "revenuecat.enabled=false")
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context.getBeansOfType(BatchTriggerTaskProvider.class)
                                    .values())
                            .flatExtracting(BatchTriggerTaskProvider::batchTriggerTasks)
                            .extracting(BatchTriggerTask::scheduleKey)
                            .containsExactlyInAnyOrder(
                                    BatchScheduleKey.DAILY_DISPATCH_AUDIT,
                                    BatchScheduleKey.MAINTENANCE_REQUEST_EXPIRY,
                                    BatchScheduleKey.MAINTENANCE_PHOTO_CLEANUP);

                    ArgumentCaptor<Runnable> action = ArgumentCaptor.forClass(Runnable.class);
                    verify(context.getBean(TaskScheduler.class), times(3))
                            .schedule(action.capture(), any(Trigger.class));
                    action.getAllValues().forEach(Runnable::run);

                    verify(context.getBean(DateBasedBatchJobLauncher.class))
                            .launch(jobNameOf(BatchScheduleKey.DAILY_DISPATCH_AUDIT), TARGET_DATE);
                    verify(context.getBean(DateBasedBatchJobLauncher.class))
                            .launch(jobNameOf(BatchScheduleKey.MAINTENANCE_REQUEST_EXPIRY), TARGET_DATE);
                    verify(context.getBean(DateBasedBatchJobLauncher.class))
                            .launch(jobNameOf(BatchScheduleKey.MAINTENANCE_PHOTO_CLEANUP), TARGET_DATE);
                });
    }

    @ParameterizedTest
    @CsvSource({"false,true", "true,false", "false,false"})
    void eitherNotificationOrSilentWakeupSwitchDisablesWakeup(boolean notificationEnabled, boolean wakeupEnabled) {
        contextRunner
                .withPropertyValues(
                        "notification.schedule.enabled=" + notificationEnabled,
                        "fcm.silent-wakeup.enabled=" + wakeupEnabled)
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context.getBeansOfType(BatchTriggerTaskProvider.class)
                                    .values())
                            .flatExtracting(BatchTriggerTaskProvider::batchTriggerTasks)
                            .extracting(BatchTriggerTask::scheduleKey)
                            .doesNotContain(BatchScheduleKey.SILENT_WAKEUP);
                });
    }

    private static String jobNameOf(BatchScheduleKey key) {
        String jobName = SCHEDULE_JOB_NAMES.get(key.name());
        assertThat(jobName).as("운영 계약에 없는 예약 키: %s", key).isNotNull();
        return jobName;
    }

    @Configuration(proxyBeanMethods = false)
    @ComponentScan(
            basePackages = "com.landy",
            useDefaultFilters = false,
            includeFilters =
                    @ComponentScan.Filter(type = FilterType.ASSIGNABLE_TYPE, classes = BatchTriggerTaskProvider.class))
    @Import({BatchTriggerScheduler.class, ScheduledBatchTrigger.class})
    static class TriggerConfiguration {

        @Bean
        Clock clock() {
            return CLOCK;
        }

        @Bean
        DateBasedBatchJobLauncher jobLauncher() {
            return mock(DateBasedBatchJobLauncher.class);
        }

        @Bean
        SubscriptionReconciliationJobLauncher subscriptionJobLauncher() {
            return mock(SubscriptionReconciliationJobLauncher.class);
        }

        @Bean
        ScheduledFailureRecorder scheduledFailureRecorder() {
            return mock(ScheduledFailureRecorder.class);
        }

        @Bean
        BatchScheduleReader scheduleReader() {
            BatchScheduleReader reader = mock(BatchScheduleReader.class);
            given(reader.readAll()).willReturn(Optional.of(Map.of()));
            return reader;
        }

        @Bean(name = BATCH_TRIGGER_TASK_SCHEDULER)
        TaskScheduler taskScheduler() {
            TaskScheduler scheduler = mock(TaskScheduler.class);
            given(scheduler.schedule(any(Runnable.class), any(Trigger.class))).willReturn(mock(ScheduledFuture.class));
            return scheduler;
        }
    }
}
