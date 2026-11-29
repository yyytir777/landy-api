package com.landy.batch.auth.infra.batch.refreshtokenhistorycleanup;

import java.time.LocalDateTime;

import org.springframework.batch.core.scope.context.ChunkContext;
import org.springframework.batch.core.step.StepContribution;
import org.springframework.batch.core.step.tasklet.Tasklet;
import org.springframework.batch.infrastructure.repeat.RepeatStatus;

/** 만료된 refresh token 이력을 한 repeat마다 작은 독립 트랜잭션으로 물리 삭제한다. */
public class RefreshTokenHistoryCleanupTasklet implements Tasklet {

    public static final String REFRESH_TOKEN_HISTORY_CLEANUP_TASKLET_NAME = "refreshTokenHistoryCleanupTasklet";

    private final RefreshTokenHistoryCleaner refreshTokenHistoryCleaner;
    private final LocalDateTime expiredBefore;
    private final int batchSize;
    private final int maxBatchesPerExecution;

    private int processedBatchCount;

    public RefreshTokenHistoryCleanupTasklet(
            RefreshTokenHistoryCleaner refreshTokenHistoryCleaner,
            LocalDateTime expiredBefore,
            int batchSize,
            int maxBatchesPerExecution) {
        if (batchSize <= 0) {
            throw new IllegalArgumentException("jwt.refresh-cleanup.batch-size는 양수여야 합니다.");
        }
        if (maxBatchesPerExecution <= 0) {
            throw new IllegalArgumentException("jwt.refresh-cleanup.max-batches-per-run은 양수여야 합니다.");
        }
        this.refreshTokenHistoryCleaner = refreshTokenHistoryCleaner;
        this.expiredBefore = expiredBefore;
        this.batchSize = batchSize;
        this.maxBatchesPerExecution = maxBatchesPerExecution;
    }

    @Override
    public RepeatStatus execute(StepContribution contribution, ChunkContext chunkContext) {
        int deletedTokenCount = refreshTokenHistoryCleaner.deleteExpiredTokens(expiredBefore, batchSize);
        processedBatchCount++;
        contribution.incrementWriteCount(deletedTokenCount);

        boolean mayHaveRemainingRows =
                deletedTokenCount == batchSize || refreshTokenHistoryCleaner.hasExpiredTokens(expiredBefore);
        if (!mayHaveRemainingRows) {
            return RepeatStatus.FINISHED;
        }
        if (processedBatchCount < maxBatchesPerExecution) {
            return RepeatStatus.CONTINUABLE;
        }
        if (deletedTokenCount < batchSize || refreshTokenHistoryCleaner.hasExpiredTokens(expiredBefore)) {
            throw new IllegalStateException("한 실행의 refresh token 정리 상한에 도달했습니다: expiredBefore="
                    + expiredBefore
                    + ", processedBatches="
                    + processedBatchCount);
        }
        return RepeatStatus.FINISHED;
    }
}
