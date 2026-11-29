package com.landy.admin.application.dto;

import java.util.List;

public record AdminBatchScheduleListResponse(List<AdminBatchScheduleSummary> schedules) {

    public static AdminBatchScheduleListResponse from(List<AdminBatchScheduleSummary> schedules) {
        return new AdminBatchScheduleListResponse(List.copyOf(schedules));
    }
}
