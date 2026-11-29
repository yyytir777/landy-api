package com.landy.batch.global.infra.batch.schedule;

import static com.landy.batch.global.config.BatchSchedulingConfig.BATCH_SCHEDULE_SYNC_TASK_SCHEDULER;

import java.lang.reflect.Method;
import java.time.Duration;
import java.util.Objects;
import java.util.concurrent.ScheduledFuture;

import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.SmartLifecycle;
import org.springframework.format.datetime.standard.DurationFormatterUtils;
import org.springframework.scheduling.TaskScheduler;
import org.springframework.scheduling.support.ScheduledMethodRunnable;
import org.springframework.stereotype.Component;
import org.springframework.util.Assert;
import org.springframework.util.ReflectionUtils;

import io.micrometer.observation.ObservationRegistry;
import lombok.extern.slf4j.Slf4j;

import com.landy.batch.global.logging.BatchLogContext;
import com.landy.batch.global.logging.ScheduledFailureRecorder;

/**
 * DB의 스케줄과 실제 예약을 주기적으로 맞춘다.
 *
 * <p>기동 시 DB 조회가 실패하면 trigger는 코드 기본값으로 예약된다. 이 주기가 없으면 그 상태가 재기동까지 유지돼
 * 어드민이 바꾼 시각과 실제 발화 시각이 조용히 갈라진다. 인스턴스가 둘 이상일 때 다른 인스턴스의 변경을 따라잡는
 * 것도 같은 경로다.
 */
@Slf4j
@Component
public class BatchScheduleSyncScheduler implements SmartLifecycle {

    private final BatchTriggerScheduler batchTriggerScheduler;
    private final ScheduledFailureRecorder scheduledFailureRecorder;
    private final TaskScheduler batchScheduleSyncTaskScheduler;
    private final Duration scheduleSyncDelay;
    private final Runnable synchronizationTask;

    private ScheduledFuture<?> synchronizationFuture;
    private volatile boolean running;

    public BatchScheduleSyncScheduler(
            BatchTriggerScheduler batchTriggerScheduler,
            ScheduledFailureRecorder scheduledFailureRecorder,
            @Qualifier(BATCH_SCHEDULE_SYNC_TASK_SCHEDULER) TaskScheduler batchScheduleSyncTaskScheduler,
            ObservationRegistry observationRegistry,
            @Value("${batch.operations.schedule-sync-delay:1m}") String scheduleSyncDelay) {
        this.batchTriggerScheduler = batchTriggerScheduler;
        this.scheduledFailureRecorder = scheduledFailureRecorder;
        this.batchScheduleSyncTaskScheduler = batchScheduleSyncTaskScheduler;
        // 기존 예약 설정의 복합 주기(1m30s)·ISO 형식·단위 없는 밀리초 입력도 보존한다.
        this.scheduleSyncDelay = DurationFormatterUtils.detectAndParse(scheduleSyncDelay);
        Assert.isTrue(this.scheduleSyncDelay.isPositive(), "배치 예약 동기화 주기는 0보다 커야 합니다.");

        // 어노테이션 없이도 기존 tasks.scheduled.execution 태그와 실패 관측을 그대로 사용한다.
        Method synchronizationMethod = Objects.requireNonNull(
                ReflectionUtils.findMethod(BatchScheduleSyncScheduler.class, "synchronizeSchedules"));
        this.synchronizationTask = new ScheduledMethodRunnable(
                this, synchronizationMethod, BATCH_SCHEDULE_SYNC_TASK_SCHEDULER, () -> observationRegistry);
    }

    /** 의존하는 trigger가 시작된 뒤 한 번 등록한다. 첫 회는 즉시, 이후는 실행 완료 시점부터 기다린다. */
    @Override
    public synchronized void start() {
        if (running) {
            return;
        }
        synchronizationFuture =
                batchScheduleSyncTaskScheduler.scheduleWithFixedDelay(synchronizationTask, scheduleSyncDelay);
        running = true;
    }

    /** 새 동기화를 막되 이미 진행 중인 DB 조회는 전용 scheduler의 종료 절차에서 마무리한다. */
    @Override
    public synchronized void stop() {
        if (!running) {
            return;
        }
        synchronizationFuture.cancel(false);
        synchronizationFuture = null;
        running = false;
    }

    @Override
    public boolean isRunning() {
        return running;
    }

    /** 실패를 관측에 남기고 다음 동기화를 계속해 DB 복구나 다른 인스턴스의 변경을 따라잡는다. */
    public void synchronizeSchedules() {
        BatchLogContext.putJobTrace("batch-schedule-sync");
        try {
            batchTriggerScheduler.synchronize();
        } catch (RuntimeException exception) {
            scheduledFailureRecorder.record(exception);
            log.error("Batch 스케줄 동기화 실패", exception);
        } finally {
            BatchLogContext.clear();
        }
    }
}
