package com.landy.admin.application.dto;

import java.time.LocalDateTime;

import com.landy.admin.application.readmodel.AdminBatchStepExecutionRow;
import com.landy.admin.domain.type.AdminBatchStepKind;

public record AdminBatchStepExecutionSummary(
        Long stepExecutionId,
        String stepName,
        AdminBatchStepKind kind,
        String status,
        String exitCode,
        String exitMessage,
        long readCount,
        long writeCount,
        long commitCount,
        long rollbackCount,
        LocalDateTime startTime,
        LocalDateTime endTime) {

    public static AdminBatchStepExecutionSummary of(AdminBatchStepExecutionRow row, AdminBatchStepKind kind) {
        return new AdminBatchStepExecutionSummary(
                row.stepExecutionId(),
                row.stepName(),
                kind,
                row.status(),
                row.exitCode(),
                row.exitMessage(),
                row.readCount(),
                row.writeCount(),
                row.commitCount(),
                row.rollbackCount(),
                row.startTime(),
                row.endTime());
    }
}
