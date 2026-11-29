package com.landy.admin.presentation.dto;

import jakarta.validation.constraints.NotNull;

import com.landy.admin.application.dto.AdminUpdateSilentWakeupSubscriptionCommand;

public record AdminUpdateSilentWakeupSubscriptionRequest(
        @NotNull Boolean subscribed) {

    public AdminUpdateSilentWakeupSubscriptionCommand toCommand() {
        return new AdminUpdateSilentWakeupSubscriptionCommand(subscribed);
    }
}
