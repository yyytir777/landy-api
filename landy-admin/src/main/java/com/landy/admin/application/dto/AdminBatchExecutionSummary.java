package com.landy.admin.application.dto;

import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;

import com.landy.admin.application.readmodel.AdminBatchExecutionRow;

public record AdminBatchExecutionSummary(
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
        boolean stale) {

    public static AdminBatchExecutionSummary of(AdminBatchExecutionRow row, boolean stale) {
        return new AdminBatchExecutionSummary(
                row.jobExecutionId(),
                row.jobName(),
                row.jobInstanceId(),
                parseTargetDate(row.targetDate()),
                row.status(),
                row.exitCode(),
                row.exitMessage(),
                row.createTime(),
                row.startTime(),
                row.endTime(),
                durationMillis(row),
                row.jobVersion(),
                stale);
    }

    private static LocalDate parseTargetDate(String rawTargetDate) {
        if (rawTargetDate == null || rawTargetDate.isBlank()) {
            return null;
        }
        try {
            return LocalDate.parse(rawTargetDate.substring(0, Math.min(10, rawTargetDate.length())));
        } catch (RuntimeException exception) {
            return null;
        }
    }

    private static Long durationMillis(AdminBatchExecutionRow row) {
        if (row.startTime() == null || row.endTime() == null) {
            return null;
        }
        return Duration.between(row.startTime(), row.endTime()).toMillis();
    }
}
