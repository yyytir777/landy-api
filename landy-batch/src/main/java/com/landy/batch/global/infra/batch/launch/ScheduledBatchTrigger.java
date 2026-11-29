package com.landy.batch.global.infra.batch.launch;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.function.Consumer;

import org.springframework.stereotype.Component;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

import com.landy.batch.global.logging.BatchLogContext;
import com.landy.batch.global.logging.ScheduledFailureRecorder;

/**
 * 날짜 기반 Batch trigger의 공통 규약을 담는다: 작업 문맥 MDC, 삼킨 실패의 스케줄 실패 기록.
 *
 * <p>trigger는 예외를 밖으로 내보내지 않는다. 스케줄러 스레드로 예외가 올라가면 그 trigger의 다음 실행이 통째로
 * 취소된다. 하루치 실패가 영구 중단이 된다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class ScheduledBatchTrigger {

    private final ScheduledFailureRecorder scheduledFailureRecorder;
    private final Clock clock;

    /** 정시 trigger. 같은 날짜의 실행을 한 흐름으로 묶도록 날짜를 trace 식별자로 쓴다. */
    public void trigger(String traceName, String label, Consumer<LocalDate> launch) {
        run(traceName, label, "시작", true, launch);
    }

    /** 재시작 trigger. 시도마다 별도 trace 식별자를 부여한다. */
    public void triggerRestart(String traceName, String label, Consumer<LocalDate> launch) {
        run(traceName, label, "재시작", false, launch);
    }

    /** 반복 복구 Job은 실행 시각을 전달하고 요청마다 독립 실행 문맥을 기록한다. */
    public void triggerWindow(String traceName, String label, Consumer<Instant> launch) {
        Instant now = clock.instant();
        BatchLogContext.putJobTrace(traceName);
        try {
            launch.accept(now);
        } catch (RuntimeException exception) {
            scheduledFailureRecorder.record(exception);
            log.error("{} Batch 시작 실패: at={}", label, now, exception);
        } finally {
            BatchLogContext.clear();
        }
    }

    private void run(
            String traceName, String label, String action, boolean dateBasedTrace, Consumer<LocalDate> launch) {
        LocalDate targetDate = LocalDate.now(clock);
        if (dateBasedTrace) {
            BatchLogContext.putJobTrace(traceName, targetDate);
        } else {
            BatchLogContext.putJobTrace(traceName);
        }
        try {
            launch.accept(targetDate);
        } catch (RuntimeException exception) {
            scheduledFailureRecorder.record(exception);
            log.error("{} Batch {} 실패: date={}", label, action, targetDate, exception);
        } finally {
            BatchLogContext.clear();
        }
    }
}
