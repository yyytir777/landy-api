package com.landy.apis.auth.presentation.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;

import com.landy.usecases.auth.application.dto.PhoneVerificationCommand;
import com.landy.usecases.user.application.type.ExternalOAuthProvider;

public record PhoneVerificationRequest(
        @NotNull ExternalOAuthProvider provider,
        @NotBlank String token,
        @NotBlank @Pattern(regexp = "^010-\\d{4}-\\d{4}$") String phone,
        String authorizationCode) {

    public PhoneVerificationCommand toCommand() {
        return new PhoneVerificationCommand(provider, token, phone, authorizationCode);
    }
}
