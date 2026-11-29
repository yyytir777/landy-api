package com.landy.admin.presentation.dto;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;

import com.landy.admin.application.dto.AdminFcmTopicSendCommand;
import com.landy.admin.application.dto.AdminPushContent;

public record AdminFcmTopicSendRequest(@Valid @NotNull AdminPushContent content) {

    public AdminFcmTopicSendCommand toCommand() {
        return new AdminFcmTopicSendCommand(content);
    }
}
