package com.landy.admin.presentation.dto;

import com.landy.admin.application.dto.AdminUpdateNotifySettingsCommand;

public record AdminUpdateNotifySettingsRequest(
        Boolean notifyDue, Boolean notifyOverdue, Boolean notifyContractExpiry, Boolean notifyContractStart) {

    public AdminUpdateNotifySettingsCommand toCommand() {
        return new AdminUpdateNotifySettingsCommand(
                notifyDue, notifyOverdue, notifyContractExpiry, notifyContractStart);
    }
}
