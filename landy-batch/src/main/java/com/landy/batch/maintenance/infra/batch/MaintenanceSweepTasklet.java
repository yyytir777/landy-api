package com.landy.batch.maintenance.infra.batch;

import java.time.Clock;
import java.time.LocalDateTime;

import org.springframework.batch.core.scope.context.ChunkContext;
import org.springframework.batch.core.step.StepContribution;
import org.springframework.batch.core.step.tasklet.Tasklet;
import org.springframework.batch.infrastructure.repeat.RepeatStatus;

import com.landy.batch.maintenance.implementation.dto.MaintenanceSweepResult;

/**
 * 집수리 정리 작업을 ID 순서로 제한된 묶음만 처리하고 항목 실패와 상한 뒤 잔여를 배치 실패로 남긴다.
 * 첫 실행 시각을 이 Step의 기준으로 고정하며, 재시작은 새 시각과 처음 ID부터 미완료 대상을 다시 확인한다.
 *
 * <p>요청 만료와 사진 정리가 같은 상한·실패 판정을 쓰므로 묶음 처리 함수만 Job마다 다르게 받는다. 빈 이름 상수는
 * 이 클래스를 공유하는 각 JobConfig가 소유한다.
 */
public class MaintenanceSweepTasklet implements Tasklet {

    /** 기준 시각으로 {@code lastId} 다음 대상을 최대 {@code pageSize}개 처리하고 다음 커서를 돌려준다. */
    @FunctionalInterface
    public interface Sweep {
        MaintenanceSweepResult sweep(LocalDateTime sweepTime, long lastId, int pageSize);
    }

    private final Sweep sweep;
    private final String label;
    private final Clock clock;
    private final int pageSize;
    private final int maxPagesPerRun;
    private LocalDateTime sweepTime;
    private long lastId;
    private int processedPages;
    private long attempted;
    private long failed;

    /** {@code label}은 실패 메시지에, {@code propertyPrefix}는 설정 오류 메시지에 쓴다. */
    public MaintenanceSweepTasklet(
            Sweep sweep, String label, String propertyPrefix, Clock clock, int pageSize, int maxPagesPerRun) {
        if (pageSize <= 0 || pageSize == Integer.MAX_VALUE) {
            throw new IllegalArgumentException(propertyPrefix + ".page-size는 1 이상 Integer.MAX_VALUE 미만이어야 합니다.");
        }
        if (maxPagesPerRun <= 0) {
            throw new IllegalArgumentException(propertyPrefix + ".max-pages-per-run은 양수여야 합니다.");
        }
        this.sweep = sweep;
        this.label = label;
        this.clock = clock;
        this.pageSize = pageSize;
        this.maxPagesPerRun = maxPagesPerRun;
    }

    /** 실패한 항목도 다음 ID로 진행하며, 조회 실패는 즉시 중단하고 항목 실패는 마지막 묶음까지 모아 보고한다. */
    @Override
    public RepeatStatus execute(StepContribution contribution, ChunkContext chunkContext) {
        if (sweepTime == null) {
            sweepTime = LocalDateTime.now(clock);
        }
        MaintenanceSweepResult sweepResult = sweep.sweep(sweepTime, lastId, pageSize);
        lastId = sweepResult.lastId();
        processedPages++;
        attempted += sweepResult.attempted();
        failed += sweepResult.failed();
        contribution.incrementWriteCount(sweepResult.succeeded());

        if (sweepResult.hasMore() && processedPages < maxPagesPerRun) {
            return RepeatStatus.CONTINUABLE;
        }
        if (failed > 0 || sweepResult.hasMore()) {
            throw new IllegalStateException(label + " 미완료: attempted=" + attempted + ", failed=" + failed
                    + ", processedPages=" + processedPages + ", remaining=" + sweepResult.hasMore());
        }
        return RepeatStatus.FINISHED;
    }
}
