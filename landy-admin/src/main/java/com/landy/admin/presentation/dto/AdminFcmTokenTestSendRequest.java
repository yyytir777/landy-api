package com.landy.admin.presentation.dto;

import jakarta.validation.constraints.NotBlank;

import com.landy.admin.application.dto.AdminFcmTokenTestSendCommand;

public record AdminFcmTokenTestSendRequest(
        @NotBlank String title, @NotBlank String body) {

    public AdminFcmTokenTestSendCommand toCommand() {
        return new AdminFcmTokenTestSendCommand(title, body);
    }
}
