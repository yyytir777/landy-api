package com.landy.apis.translation.presentation.dto;

import io.swagger.v3.oas.annotations.media.Schema;

import com.landy.usecases.translation.application.dto.TranslateReplyCommand;

public record TranslateReplyRequest(
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, minLength = 1, maxLength = 2048)
        String analysisToken,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, minLength = 1, maxLength = 3000)
        String reviewedReplyKo) {

    public TranslateReplyCommand toCommand() {
        return new TranslateReplyCommand(analysisToken, reviewedReplyKo);
    }
}
