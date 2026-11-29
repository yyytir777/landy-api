package com.landy.admin.application.dto;

public record AdminUpdateBatchScheduleCommand(String cronExpression, Boolean enabled) {}
