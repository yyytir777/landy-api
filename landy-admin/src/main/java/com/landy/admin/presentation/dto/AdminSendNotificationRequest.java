package com.landy.admin.presentation.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;

import com.landy.admin.application.dto.AdminSendNotificationCommand;

public record AdminSendNotificationRequest(
        @NotNull Long userId,
        @NotBlank String title,
        @NotBlank String body) {

    public AdminSendNotificationCommand toCommand() {
        return new AdminSendNotificationCommand(userId, title, body);
    }
}
