package com.landy.usecases.translation.application.dto;

import com.landy.usecases.global.exception.BusinessException;
import com.landy.usecases.global.exception.ErrorCode;

final class TranslationInput {

    private TranslationInput() {}

    static void requireMessage(String text) {
        if (text == null
                || text.codePoints().noneMatch(c -> !Character.isWhitespace(c) && !Character.isSpaceChar(c))
                || text.codePointCount(0, text.length()) > 3000) {
            throw BusinessException.of(ErrorCode.REQUEST_BODY_INVALID);
        }
    }
}
