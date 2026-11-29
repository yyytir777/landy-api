package com.landy.admin.application.dto;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

public record AdminBatchExecutionDetailResponse(
        Long executionId,
        String jobName,
        Long jobInstanceId,
        LocalDate targetDate,
        String status,
        String exitCode,
        String exitMessage,
        LocalDateTime createTime,
        LocalDateTime startTime,
        LocalDateTime endTime,
        Long durationMillis,
        String jobVersion,
        boolean stale,
        List<AdminBatchStepExecutionSummary> steps) {

    public static AdminBatchExecutionDetailResponse of(
            AdminBatchExecutionSummary summary, List<AdminBatchStepExecutionSummary> steps) {
        return new AdminBatchExecutionDetailResponse(
                summary.executionId(),
                summary.jobName(),
                summary.jobInstanceId(),
                summary.targetDate(),
                summary.status(),
                summary.exitCode(),
                summary.exitMessage(),
                summary.createTime(),
                summary.startTime(),
                summary.endTime(),
                summary.durationMillis(),
                summary.jobVersion(),
                summary.stale(),
                List.copyOf(steps));
    }
}
