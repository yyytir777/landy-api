package com.landy.usecases.user.application.dto;

public record UpdateNotificationSettingsCommand(
        Boolean notifyDue,
        Boolean notifyOverdue,
        Boolean notifyContractExpiry,
        Boolean notifyContractStart,
        Boolean alimtalkEnabled) {}
