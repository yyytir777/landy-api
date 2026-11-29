package com.landy.apis.translation.presentation.dto;

import io.swagger.v3.oas.annotations.media.Schema;

import com.landy.usecases.translation.application.dto.AnalyzeMessageCommand;

public record AnalyzeMessageRequest(
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, minLength = 1, maxLength = 3000)
        String sourceText) {

    public AnalyzeMessageCommand toCommand() {
        return new AnalyzeMessageCommand(sourceText);
    }
}
