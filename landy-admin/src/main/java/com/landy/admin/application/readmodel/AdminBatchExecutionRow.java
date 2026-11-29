package com.landy.admin.application.readmodel;

import java.time.LocalDateTime;

/** 어드민이 Batch 메타데이터에서 읽는 실행 이력이다. */
public record AdminBatchExecutionRow(
        Long jobExecutionId,
        String jobName,
        Long jobInstanceId,
        String status,
        String exitCode,
        String exitMessage,
        LocalDateTime createTime,
        LocalDateTime startTime,
        LocalDateTime endTime,
        LocalDateTime lastUpdated,
        String targetDate,
        String jobVersion) {}
