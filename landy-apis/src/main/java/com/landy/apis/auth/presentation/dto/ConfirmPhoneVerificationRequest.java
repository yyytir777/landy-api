package com.landy.apis.auth.presentation.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;

import com.landy.usecases.auth.application.dto.ConfirmPhoneVerificationCommand;

public record ConfirmPhoneVerificationRequest(
        @NotBlank @Pattern(regexp = "^\\d{6}$") String code) {

    public ConfirmPhoneVerificationCommand toCommand() {
        return new ConfirmPhoneVerificationCommand(code);
    }
}
