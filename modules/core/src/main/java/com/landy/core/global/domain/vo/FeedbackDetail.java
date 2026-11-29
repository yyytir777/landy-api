package com.landy.core.global.domain.vo;

import com.landy.usecases.global.exception.BusinessException;
import com.landy.usecases.global.exception.ErrorCode;

/** 두 의견 수집 경로가 공유하는 500 UTF-16 길이와 ECMAScript trim 규칙이다. */
public record FeedbackDetail(String value) {

    public FeedbackDetail {
        if (value != null && value.length() > 500) {
            throw BusinessException.of(ErrorCode.REQUEST_BODY_INVALID);
        }
        value = trim(value);
    }

    public static FeedbackDetail of(String value) {
        return new FeedbackDetail(value);
    }

    private static String trim(String value) {
        if (value == null) {
            return null;
        }
        int start = 0;
        int end = value.length();
        while (start < end && isTrimCharacter(value.charAt(start))) {
            start++;
        }
        while (end > start && isTrimCharacter(value.charAt(end - 1))) {
            end--;
        }
        return start == end ? null : value.substring(start, end);
    }

    private static boolean isTrimCharacter(char character) {
        return (character >= '\u0009' && character <= '\r')
                || character == '\u0020'
                || character == '\u00a0'
                || character == '\u1680'
                || (character >= '\u2000' && character <= '\u200a')
                || character == '\u2028'
                || character == '\u2029'
                || character == '\u202f'
                || character == '\u205f'
                || character == '\u3000'
                || character == '\ufeff';
    }
}
