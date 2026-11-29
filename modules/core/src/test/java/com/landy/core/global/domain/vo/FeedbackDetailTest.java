package com.landy.core.global.domain.vo;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

import com.landy.usecases.global.exception.BusinessException;
import com.landy.usecases.global.exception.ErrorCode;

class FeedbackDetailTest {

    @ParameterizedTest
    @NullAndEmptySource
    @DisplayName("입력하지 않은 의견은 NULL로 저장할 수 있다")
    void absentDetailIsNull(String raw) {
        assertThat(FeedbackDetail.of(raw).value()).isNull();
    }

    @ParameterizedTest
    @ValueSource(
            ints = {
                0x0009, 0x000A, 0x000B, 0x000C, 0x000D, 0x0020, 0x00A0, 0x1680, 0x2000, 0x2001, 0x2002, 0x2003, 0x2004,
                0x2005, 0x2006, 0x2007, 0x2008, 0x2009, 0x200A, 0x2028, 0x2029, 0x202F, 0x205F, 0x3000, 0xFEFF
            })
    @DisplayName("앱에서 비운 것으로 보는 앞뒤 공백은 서버에서도 제거한다")
    void javascriptWhitespaceIsTrimmed(int codePoint) {
        String whitespace = Character.toString(codePoint);

        assertThat(FeedbackDetail.of(whitespace + "작성한 의견" + whitespace).value())
                .isEqualTo("작성한 의견");
        assertThat(FeedbackDetail.of(whitespace.repeat(3)).value()).isNull();
    }

    @Test
    @DisplayName("의견 본문 안의 공백과 줄바꿈 및 일반 Unicode 문자는 보존한다")
    void keepsInternalWhitespaceAndUnicodeContent() {
        String content = "입력 항목이\n많아요 \u200B 😀";

        assertThat(FeedbackDetail.of(" \u00A0" + content + "\u202F ").value()).isEqualTo(content);
    }

    @ParameterizedTest
    @ValueSource(ints = {499, 500})
    @DisplayName("원문이 UTF-16 500자 이내이면 의견을 보존한다")
    void acceptsRawUtf16LengthAtBoundary(int length) {
        String content = "가".repeat(length);

        assertThat(FeedbackDetail.of(content).value()).isEqualTo(content);
    }

    @Test
    @DisplayName("UTF-16 501자 원문은 공백 제거로 줄어들더라도 거절한다")
    void rejectsOversizedRawInputBeforeTrimming() {
        assertInvalid("가".repeat(501));
        assertInvalid(" ".repeat(501));
        assertInvalid("😀".repeat(250) + "가");
    }

    @Test
    @DisplayName("보조 평면 문자는 UTF-16 두 자리로 세어 앱의 500자 제한과 맞춘다")
    void acceptsFiveHundredUtf16UnitsOfSupplementaryCharacters() {
        String content = "😀".repeat(250);

        assertThat(FeedbackDetail.of(content).value()).isEqualTo(content);
    }

    private static void assertInvalid(String content) {
        assertThatThrownBy(() -> FeedbackDetail.of(content))
                .isInstanceOf(BusinessException.class)
                .extracting(exception -> ((BusinessException) exception).getErrorCode())
                .isEqualTo(ErrorCode.REQUEST_BODY_INVALID);
    }
}
