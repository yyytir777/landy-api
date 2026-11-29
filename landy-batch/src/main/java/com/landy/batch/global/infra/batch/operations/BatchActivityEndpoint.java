package com.landy.batch.global.infra.batch.operations;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.Map;

import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.actuate.endpoint.annotation.Endpoint;
import org.springframework.boot.actuate.endpoint.annotation.ReadOperation;
import org.springframework.dao.DataAccessException;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;
import org.springframework.stereotype.Component;

import lombok.extern.slf4j.Slf4j;

import com.landy.batch.global.config.BatchExecutorConfig;
import com.landy.batch.global.infra.batch.persistence.BatchExecutionStatusRepository;
import com.landy.batch.global.infra.batch.schedule.BatchTriggerScheduler;

/**
 * 지금 Batch Job이 돌고 있는지 알린다. 배포가 인스턴스를 교체해도 되는지 판단하는 데 쓴다.
 *
 * <p>두 가지를 함께 본다. <b>이 프로세스의 batch executor</b>는 worker 1개·대기열 0개라 active thread 수가 곧 이
 * JVM의 실행 여부다. 여기에 <b>Batch 메타데이터</b>를 더한다. 인스턴스가 여럿이면 ALB가 요청을 아무 인스턴스에나
 * 보내므로, 자기 JVM만 보면 옆 인스턴스가 돌리는 Job을 못 보고 "교체해도 된다"고 답한다. 메타데이터는 하나라
 * 클러스터 전체의 답이 된다.
 *
 * <p>강제 종료로 {@code STARTED}에 박힌 행은 아무도 돌리고 있지 않으므로 제외한다. 그러지 않으면 사람이 손대기
 * 전까지 모든 배포가 막힌다. 기준은 어드민의 stale 판정과 같은 {@code batch.operations.running-warning-age}다.
 *
 * <p>조회가 실패하면 이 JVM의 상태만으로 답한다. 배포를 세우는 쪽이 더 위험하기 때문이다.
 *
 * <p>실행 중인지와 실제 예약 시각이 임박했는지만 돌려준다. 어떤 Job인지는 어드민 실행 이력이 답한다.
 */
@Slf4j
@Component
@Endpoint(id = "batchactivity")
public class BatchActivityEndpoint {

    private static final Duration DEPLOY_LEAD = Duration.ofMinutes(10);
    private static final Duration DEPLOY_TAIL = Duration.ofMinutes(2);

    private final ThreadPoolTaskExecutor batchTaskExecutor;
    private final BatchExecutionStatusRepository executionStatusRepository;
    private final BatchTriggerScheduler triggerScheduler;
    private final Clock clock;
    private final Duration runningWarningAge;

    public BatchActivityEndpoint(
            @Qualifier(BatchExecutorConfig.BATCH_TASK_EXECUTOR) ThreadPoolTaskExecutor batchTaskExecutor,
            BatchExecutionStatusRepository executionStatusRepository,
            BatchTriggerScheduler triggerScheduler,
            Clock clock,
            @Value("${batch.operations.running-warning-age:10m}") Duration runningWarningAge) {
        if (runningWarningAge.isZero() || runningWarningAge.isNegative()) {
            throw new IllegalArgumentException("batch.operations.running-warning-age는 양수여야 합니다.");
        }
        this.batchTaskExecutor = batchTaskExecutor;
        this.executionStatusRepository = executionStatusRepository;
        this.triggerScheduler = triggerScheduler;
        this.clock = clock;
        this.runningWarningAge = runningWarningAge;
    }

    @ReadOperation
    public Map<String, Boolean> batchActivity() {
        Instant now = clock.instant();
        boolean running = batchTaskExecutor.getActiveCount() > 0 || otherInstanceIsRunning();
        boolean startingSoon = triggerScheduler.hasExecutionBetween(now.minus(DEPLOY_TAIL), now.plus(DEPLOY_LEAD));
        return Map.of("running", running, "startingSoon", startingSoon);
    }

    private boolean otherInstanceIsRunning() {
        // Batch가 JVM 기본 시간대로 기록하므로 같은 시간대에서 비교한다.
        LocalDateTime threshold =
                LocalDateTime.now(clock.withZone(ZoneId.systemDefault())).minus(runningWarningAge);
        try {
            return executionStatusRepository.hasActiveExecutionSince(threshold);
        } catch (DataAccessException queryFailure) {
            log.warn("Batch 실행 여부를 메타데이터에서 확인하지 못해 이 인스턴스 상태만으로 답합니다.", queryFailure);
            return false;
        }
    }
}
