package com.landy.apis.user.presentation.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;

import com.landy.usecases.notification.application.dto.RegisterFcmTokenCommand;
import com.landy.usecases.notification.application.type.ExternalPlatform;

public record RegisterFcmTokenRequest(
        @NotBlank String token, @NotNull ExternalPlatform platform) {

    public RegisterFcmTokenCommand toCommand() {
        return new RegisterFcmTokenCommand(token, platform);
    }
}
