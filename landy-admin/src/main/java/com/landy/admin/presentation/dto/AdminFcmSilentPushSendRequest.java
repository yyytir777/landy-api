package com.landy.admin.presentation.dto;

import java.util.Map;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;

import com.landy.admin.application.dto.AdminFcmSilentPushSendCommand;

public record AdminFcmSilentPushSendRequest(@NotEmpty Map<@NotBlank String, @NotBlank String> data) {

    public AdminFcmSilentPushSendCommand toCommand() {
        return new AdminFcmSilentPushSendCommand(data);
    }
}
