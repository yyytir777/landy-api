package com.landy.apis.auth.presentation.dto;

import jakarta.validation.constraints.NotBlank;

import com.landy.usecases.auth.application.dto.RefreshCommand;

public record RefreshRequest(@NotBlank String refreshToken) {

    public RefreshCommand toCommand() {
        return new RefreshCommand(refreshToken);
    }
}
