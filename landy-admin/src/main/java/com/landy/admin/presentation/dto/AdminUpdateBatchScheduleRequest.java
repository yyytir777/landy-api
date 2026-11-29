package com.landy.admin.presentation.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;

import com.landy.admin.application.dto.AdminUpdateBatchScheduleCommand;

/** 실행 시간대는 서버 Clock을 따르므로 요청으로 받지 않는다. */
public record AdminUpdateBatchScheduleRequest(
        @NotBlank String cronExpression, @NotNull Boolean enabled) {

    public AdminUpdateBatchScheduleCommand toCommand() {
        return new AdminUpdateBatchScheduleCommand(cronExpression, enabled);
    }
}
