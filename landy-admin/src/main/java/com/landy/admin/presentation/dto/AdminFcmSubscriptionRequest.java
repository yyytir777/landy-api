package com.landy.admin.presentation.dto;

import java.util.List;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.Size;

import com.landy.admin.application.dto.AdminFcmSubscriptionCommand;

public record AdminFcmSubscriptionRequest(
        @NotEmpty @Size(max = 1000) List<@NotBlank String> tokens) {

    public AdminFcmSubscriptionCommand toCommand() {
        return new AdminFcmSubscriptionCommand(tokens);
    }
}
