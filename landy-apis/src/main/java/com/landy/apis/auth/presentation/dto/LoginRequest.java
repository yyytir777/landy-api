package com.landy.apis.auth.presentation.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;

import com.landy.usecases.auth.application.dto.LoginCommand;
import com.landy.usecases.user.application.type.ExternalOAuthProvider;

public record LoginRequest(
        @NotNull ExternalOAuthProvider provider, @NotBlank String token) {

    public LoginCommand toCommand() {
        return new LoginCommand(provider, token);
    }
}
