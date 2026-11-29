package com.landy.usecases.translation.application.dto;

import com.landy.usecases.global.exception.BusinessException;
import com.landy.usecases.global.exception.ErrorCode;

public record TranslateReplyCommand(String analysisToken, String reviewedReplyKo) {

    public TranslateReplyCommand {
        TranslationInput.requireMessage(reviewedReplyKo);
        if (analysisToken == null || analysisToken.isBlank() || analysisToken.length() > 2048) {
            throw BusinessException.of(ErrorCode.REQUEST_BODY_INVALID);
        }
    }
}
