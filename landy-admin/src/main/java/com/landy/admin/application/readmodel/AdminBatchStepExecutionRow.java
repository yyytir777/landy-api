package com.landy.admin.application.readmodel;

import java.time.LocalDateTime;

/** 어드민이 Batch 메타데이터에서 읽는 실행 이력이다. */
public record AdminBatchStepExecutionRow(
        Long stepExecutionId,
        String stepName,
        String status,
        String exitCode,
        String exitMessage,
        long readCount,
        long writeCount,
        long commitCount,
        long rollbackCount,
        LocalDateTime startTime,
        LocalDateTime endTime) {}
