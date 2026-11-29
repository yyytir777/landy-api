package com.landy.apis.rental.tenant.presentation.dto;

import jakarta.validation.constraints.NotNull;

import com.landy.usecases.rental.tenant.application.dto.TenantNotificationCommand;

public record TenantNotificationRequest(@NotNull Boolean notifyEnabled) {

    public TenantNotificationCommand toCommand() {
        return new TenantNotificationCommand(notifyEnabled);
    }
}
