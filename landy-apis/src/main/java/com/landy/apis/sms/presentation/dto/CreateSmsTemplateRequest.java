package com.landy.apis.sms.presentation.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

import com.landy.usecases.sms.application.dto.CreateSmsTemplateCommand;

public record CreateSmsTemplateRequest(
        @NotBlank @Size(max = 40) String name,
        @NotBlank @Size(max = 1000) String body) {

    public CreateSmsTemplateCommand toCommand() {
        return new CreateSmsTemplateCommand(name, body);
    }
}
