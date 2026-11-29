package com.landy.admin.application.dto;

public record AdminUpdateNotifySettingsCommand(
        Boolean notifyDue, Boolean notifyOverdue, Boolean notifyContractExpiry, Boolean notifyContractStart) {}
