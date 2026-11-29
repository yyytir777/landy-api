package com.landy.apis.notification.presentation.dto;

import java.util.List;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;

import com.landy.usecases.notification.application.dto.ReadNotificationsCommand;

public record ReadNotificationsRequest(List<@NotNull @Positive Long> notificationIds) {

    public ReadNotificationsCommand toCommand() {
        return new ReadNotificationsCommand(notificationIds);
    }
}
