package com.landy.admin.application.dto;

import java.time.LocalDateTime;

import com.landy.admin.domain.entity.AdminBatchSchedule;

public record AdminBatchScheduleSummary(
        String key,
        String jobName,
        String label,
        String cronExpression,
        boolean enabled,
        LocalDateTime nextExecutionAt,
        LocalDateTime updatedAt) {

    public static AdminBatchScheduleSummary of(AdminBatchSchedule schedule, LocalDateTime nextExecutionAt) {
        return new AdminBatchScheduleSummary(
                schedule.getScheduleKey().name(),
                schedule.getScheduleKey().getJobName(),
                schedule.getScheduleKey().getLabel(),
                schedule.getCronExpression(),
                schedule.isEnabled(),
                nextExecutionAt,
                schedule.getUpdatedAt());
    }
}
