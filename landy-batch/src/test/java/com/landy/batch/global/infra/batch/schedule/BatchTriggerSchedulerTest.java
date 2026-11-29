package com.landy.batch.global.infra.batch.schedule;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.scheduling.TaskScheduler;
import org.springframework.scheduling.Trigger;

import com.landy.batch.global.domain.batch.BatchScheduleKey;

@ExtendWith(MockitoExtension.class)
@DisplayName("DB 스케줄 기반 Batch trigger 등록")
class BatchTriggerSchedulerTest {

    private static final Clock CLOCK = Clock.system(ZoneId.of("Asia/Seoul"));

    @Mock
    private TaskScheduler taskScheduler;

    @Mock
    private BatchScheduleReader scheduleReader;

    @Mock
    private ScheduledFuture<?> future;

    private final AtomicInteger runCount = new AtomicInteger();

    @BeforeEach
    void setUp() {
        runCount.set(0);
    }

    @Test
    void skipsSchedulingWhenTriggerIsDisabled() {
        given(scheduleReader.readAll()).willReturn(snapshots("0 0 9 * * *", false));
        BatchTriggerScheduler scheduler = scheduler();

        scheduler.start();

        verify(taskScheduler, org.mockito.Mockito.never()).schedule(any(Runnable.class), any(Trigger.class));
    }

    @Test
    void reschedulesOnlyWhenStoredScheduleChanged() {
        given(scheduleReader.readAll())
                .willReturn(snapshots("0 0 9 * * *", true))
                .willReturn(snapshots("0 0 9 * * *", true))
                .willReturn(snapshots("0 30 8 * * *", true));
        BatchTriggerScheduler scheduler = scheduler();

        scheduler.start();
        scheduler.synchronize();
        scheduler.synchronize();

        // 같은 값으로 다시 동기화하면 예약을 건드리지 않고, 값이 바뀐 회차에만 다시 예약한다.
        verify(taskScheduler, org.mockito.Mockito.times(2)).schedule(any(Runnable.class), any(Trigger.class));
    }

    @Test
    void computesNextExecutionFromAppliedSchedule() {
        given(scheduleReader.readAll()).willReturn(snapshots("0 0 9 * * *", true));
        BatchTriggerScheduler scheduler = scheduler();
        scheduler.start();

        Instant from = Instant.parse("2026-09-03T00:30:00Z");

        assertThat(scheduler.nextExecution(BatchScheduleKey.DAILY_NOTIFICATION, from))
                .contains(Instant.parse("2026-09-03T00:00:00Z").plusSeconds(24 * 60 * 60));
    }

    @Test
    void runsRegisteredActionWhenTriggerFires() {
        given(scheduleReader.readAll()).willReturn(snapshots("0 0 9 * * *", true));
        BatchTriggerScheduler scheduler = scheduler();

        scheduler.start();

        ArgumentCaptor<Runnable> captor = ArgumentCaptor.forClass(Runnable.class);
        verify(taskScheduler).schedule(captor.capture(), any(Trigger.class));
        captor.getValue().run();
        assertThat(runCount.get()).isEqualTo(1);
    }

    @Test
    void detectsChangedCronAcrossMidnightForDeploymentWindow() {
        given(scheduleReader.readAll()).willReturn(snapshots("0 5 0 * * *", true));
        BatchTriggerScheduler scheduler = scheduler();
        scheduler.start();

        assertThat(scheduler.hasExecutionBetween(
                        Instant.parse("2026-09-21T14:56:00Z"), Instant.parse("2026-09-21T15:08:00Z")))
                .isTrue();
        assertThat(scheduler.hasExecutionBetween(
                        Instant.parse("2026-09-21T15:05:00Z"), Instant.parse("2026-09-21T15:17:00Z")))
                .isFalse();
    }

    @Test
    void doesNotBlockDeploymentForDisabledTrigger() {
        given(scheduleReader.readAll()).willReturn(snapshots("0 0 14 * * *", false));
        BatchTriggerScheduler scheduler = scheduler();
        scheduler.start();

        assertThat(scheduler.hasExecutionBetween(
                        Instant.parse("2026-09-21T04:53:00Z"), Instant.parse("2026-09-21T05:05:00Z")))
                .isFalse();
    }

    @Test
    void frequentReconciliationIsScheduledWithoutPermanentlyBlockingDeployment() {
        given(scheduleReader.readAll()).willReturn(Optional.of(Map.of()));
        BatchTriggerTaskProvider provider = () ->
                List.of(new BatchTriggerTask(BatchScheduleKey.SUBSCRIPTION_RECONCILIATION, runCount::incrementAndGet));
        BatchTriggerScheduler scheduler =
                new BatchTriggerScheduler(taskScheduler, scheduleReader, CLOCK, List.of(provider));
        scheduler.start();
        Instant from = Instant.parse("2026-10-06T00:01:00Z");

        assertThat(scheduler.nextExecution(BatchScheduleKey.SUBSCRIPTION_RECONCILIATION, from))
                .contains(Instant.parse("2026-10-06T00:05:30Z"));
        assertThat(scheduler.hasExecutionBetween(from, from.plusSeconds(10 * 60)))
                .isFalse();
        verify(taskScheduler).schedule(any(Runnable.class), any(Trigger.class));
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void failedSynchronizationPreservesTheAppliedEnabledFlagAndCustomCron(boolean enabled) {
        given(scheduleReader.readAll())
                .willReturn(snapshots("0 0 14 * * *", enabled))
                .willReturn(Optional.empty());
        BatchTriggerScheduler scheduler = scheduler();
        scheduler.start();
        Instant from = Instant.parse("2026-09-21T00:00:00Z");
        Optional<Instant> beforeFailure = scheduler.nextExecution(BatchScheduleKey.DAILY_NOTIFICATION, from);

        scheduler.synchronize();

        assertThat(scheduler.nextExecution(BatchScheduleKey.DAILY_NOTIFICATION, from))
                .isEqualTo(beforeFailure);
        if (enabled) {
            assertThat(beforeFailure).contains(Instant.parse("2026-09-21T05:00:00Z"));
        } else {
            assertThat(beforeFailure).isEmpty();
        }
        verify(taskScheduler, times(enabled ? 1 : 0)).schedule(any(Runnable.class), any(Trigger.class));
        verify(future, never()).cancel(false);
    }

    @Test
    void firstBootFailureUsesDefaultsAndLaterSuccessfulReadReplacesThem() {
        given(scheduleReader.readAll())
                .willReturn(Optional.empty())
                .willReturn(Optional.empty())
                .willReturn(snapshots("0 0 14 * * *", false));
        BatchTriggerScheduler scheduler = scheduler();
        Instant from = Instant.parse("2026-09-20T23:00:00Z");

        scheduler.start();
        scheduler.synchronize();

        assertThat(scheduler.nextExecution(BatchScheduleKey.DAILY_NOTIFICATION, from))
                .contains(Instant.parse("2026-09-21T00:00:00Z"));
        verify(taskScheduler, times(1)).schedule(any(Runnable.class), any(Trigger.class));
        scheduler.synchronize();
        assertThat(scheduler.nextExecution(BatchScheduleKey.DAILY_NOTIFICATION, from))
                .isEmpty();
        verify(future).cancel(false);
    }

    @Test
    void successfulEmptySnapshotAppliesDefaultsAfterStoredRowsAreDeleted() {
        given(scheduleReader.readAll())
                .willReturn(snapshots("0 0 14 * * *", false))
                .willReturn(Optional.of(Map.of()));
        BatchTriggerScheduler scheduler = scheduler();
        scheduler.start();

        scheduler.synchronize();

        assertThat(scheduler.nextExecution(BatchScheduleKey.DAILY_NOTIFICATION, Instant.parse("2026-09-20T23:00:00Z")))
                .contains(Instant.parse("2026-09-21T00:00:00Z"));
        verify(taskScheduler).schedule(any(Runnable.class), any(Trigger.class));
    }

    private BatchTriggerScheduler scheduler() {
        // 비활성 trigger 테스트에서는 예약이 일어나지 않으므로 lenient로 둔다.
        // schedule의 반환 타입이 와일드카드라 willReturn 대신 answer로 고정한다.
        lenient()
                .when(taskScheduler.schedule(any(Runnable.class), any(Trigger.class)))
                .thenAnswer(invocation -> future);
        BatchTriggerTaskProvider provider =
                () -> List.of(new BatchTriggerTask(BatchScheduleKey.DAILY_NOTIFICATION, runCount::incrementAndGet));
        return new BatchTriggerScheduler(taskScheduler, scheduleReader, CLOCK, List.of(provider));
    }

    private Optional<Map<BatchScheduleKey, BatchScheduleSnapshot>> snapshots(String cron, boolean enabled) {
        Map<BatchScheduleKey, BatchScheduleSnapshot> snapshots = new EnumMap<>(BatchScheduleKey.class);
        snapshots.put(
                BatchScheduleKey.DAILY_NOTIFICATION,
                new BatchScheduleSnapshot(BatchScheduleKey.DAILY_NOTIFICATION, cron, enabled));
        return Optional.of(snapshots);
    }
}
