package com.landy.batch.global.infra.batch.schedule;

import java.time.Clock;
import java.time.Instant;
import java.time.ZonedDateTime;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ScheduledFuture;

import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.SmartLifecycle;
import org.springframework.scheduling.TaskScheduler;
import org.springframework.scheduling.support.CronExpression;
import org.springframework.scheduling.support.CronTrigger;
import org.springframework.stereotype.Component;

import lombok.extern.slf4j.Slf4j;

import com.landy.batch.global.config.BatchSchedulingConfig;
import com.landy.batch.global.domain.batch.BatchScheduleKey;

/**
 * 날짜 기반 Batch trigger를 DB 스케줄로 등록하고, 값이 바뀌면 다시 등록한다.
 *
 * <p>발화 시간대는 애플리케이션 Clock을 따른다. Job의 {@code targetDate}가 같은 Clock으로 계산되므로, 둘을 따로
 * 두면 자정 근처에서 발화 날짜와 처리 날짜가 어긋날 수 있다.
 *
 * <p>{@code @Scheduled}는 기동 시점에 시각이 고정돼 어드민 변경을 반영할 수 없다. 대신 여기서 직접 예약하고 현재 예약값을
 * 들고 있다가, 주기 동기화에서 달라진 trigger만 취소 후 재예약한다. 관리자와 실행기는 DB 설정만 공유하며,
 * 모든 실행 인스턴스가 다음 동기화에서 같은 시각으로 수렴한다.
 */
@Slf4j
@Component
public class BatchTriggerScheduler implements SmartLifecycle {

    private final TaskScheduler taskScheduler;
    private final BatchScheduleReader scheduleReader;
    private final Clock clock;
    private final Map<BatchScheduleKey, Runnable> actions = new ConcurrentHashMap<>();
    private final Map<BatchScheduleKey, ScheduledFuture<?>> futures = new ConcurrentHashMap<>();
    private final Map<BatchScheduleKey, BatchScheduleSnapshot> applied = new ConcurrentHashMap<>();

    private volatile boolean running;

    public BatchTriggerScheduler(
            @Qualifier(BatchSchedulingConfig.BATCH_TRIGGER_TASK_SCHEDULER) TaskScheduler taskScheduler,
            BatchScheduleReader scheduleReader,
            Clock clock,
            List<BatchTriggerTaskProvider> taskProviders) {
        this.taskScheduler = taskScheduler;
        this.scheduleReader = scheduleReader;
        this.clock = clock;
        taskProviders.stream()
                .flatMap(provider -> provider.batchTriggerTasks().stream())
                .forEach(task -> actions.put(task.scheduleKey(), task.action()));
    }

    @Override
    public void start() {
        running = true;
        synchronize();
    }

    @Override
    public void stop() {
        running = false;
        futures.keySet().forEach(this::cancel);
        applied.clear();
    }

    @Override
    public boolean isRunning() {
        return running;
    }

    /** DB 스케줄과 현재 예약을 맞춘다. 달라진 trigger만 다시 예약한다. */
    public void synchronize() {
        if (!running) {
            return;
        }
        // 조회 실패를 빈 DB와 혼동하면 어드민이 꺼 둔 예약이 기본값(enabled=true)으로 다시 켜진다.
        // 성공한 조회에서 행이 없으면 기본값을 적용하고, 실패 시에는 이 JVM이 이미 적용한 값을 유지한다.
        // 첫 기동에는 applied가 비어 있으므로 아래 getOrDefault가 기존 startup fallback을 제공한다.
        Map<BatchScheduleKey, BatchScheduleSnapshot> desired =
                scheduleReader.readAll().orElseGet(() -> Map.copyOf(applied));
        actions.keySet().forEach(key -> {
            BatchScheduleSnapshot snapshot = desired.getOrDefault(key, BatchScheduleSnapshot.fallback(key));
            apply(snapshot);
        });
    }

    /** 등록되지 않은 trigger는 이 인스턴스에서 실행 대상이 아니므로 조용히 무시한다. */
    private void apply(BatchScheduleSnapshot snapshot) {
        BatchScheduleKey key = snapshot.scheduleKey();
        Runnable action = actions.get(key);
        if (action == null || snapshot.equals(applied.get(key))) {
            return;
        }

        cancel(key);
        applied.put(key, snapshot);
        if (!snapshot.enabled()) {
            log.info("Batch trigger가 비활성화됐습니다: key={}", key);
            return;
        }
        try {
            CronTrigger trigger = new CronTrigger(snapshot.cronExpression(), clock.getZone());
            ScheduledFuture<?> future = taskScheduler.schedule(action, trigger);
            if (future != null) {
                futures.put(key, future);
            }
            log.info(
                    "Batch trigger를 예약했습니다: key={}, cron={}, zone={}", key, snapshot.cronExpression(), clock.getZone());
        } catch (RuntimeException exception) {
            // 저장 시 검증하므로 정상 경로에서는 오지 않는다. 한 trigger의 실패가 나머지 예약을 막지 않게 한다.
            log.error("Batch trigger 예약에 실패했습니다: key={}, cron={}", key, snapshot.cronExpression(), exception);
        }
    }

    private void cancel(BatchScheduleKey key) {
        ScheduledFuture<?> future = futures.remove(key);
        if (future != null) {
            future.cancel(false);
        }
    }

    /** 실행기 내부의 현재 예약값으로 다음 발화 시각을 계산한다. DB 변경의 반영 전에는 이전 예약을 따른다. */
    public Optional<Instant> nextExecution(BatchScheduleKey key, Instant from) {
        BatchScheduleSnapshot snapshot = applied.get(key);
        if (snapshot == null || !snapshot.enabled()) {
            return Optional.empty();
        }
        CronExpression cronExpression = CronExpression.parse(snapshot.cronExpression());
        ZonedDateTime zonedFrom = from.atZone(clock.getZone());
        ZonedDateTime nextExecution = cronExpression.next(zonedFrom);
        return Optional.ofNullable(nextExecution).map(ZonedDateTime::toInstant);
    }

    /** 배포 게이트가 기본 cron 대신 실제 예약값으로 발화 직전·직후 구간을 확인한다. 자정을 넘는 창도 포함한다. */
    public boolean hasExecutionBetween(Instant fromExclusive, Instant untilInclusive) {
        return applied.keySet().stream()
                .filter(BatchScheduleKey::requiresDeployPrediction)
                .map(key -> nextExecution(key, fromExclusive))
                .flatMap(Optional::stream)
                .anyMatch(next -> !next.isAfter(untilInclusive));
    }
}
