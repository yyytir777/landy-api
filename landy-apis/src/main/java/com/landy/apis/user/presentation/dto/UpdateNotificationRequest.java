package com.landy.apis.user.presentation.dto;

import com.landy.usecases.user.application.dto.UpdateNotificationSettingsCommand;

/** 부분 수정이다. 생략한 값은 유지한다. */
public record UpdateNotificationRequest(
        Boolean notifyDue,
        Boolean notifyOverdue,
        Boolean notifyContractExpiry,
        Boolean notifyContractStart,
        Boolean alimtalkEnabled) {

    public UpdateNotificationSettingsCommand toCommand() {
        return new UpdateNotificationSettingsCommand(
                notifyDue, notifyOverdue, notifyContractExpiry, notifyContractStart, alimtalkEnabled);
    }
}
