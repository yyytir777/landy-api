package com.landy.core.auth.implementation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

class ReviewPhonePolicyTest {

    private static final String REVIEW_PHONE = "010-0000-0000";
    private static final String REVIEW_CODE = "246810";

    @Test
    @DisplayName("고정 인증번호가 있으면 설정한 예약 번호만 예외 대상이다")
    void appliesOnlyToConfiguredReviewPhone() {
        ReviewPhonePolicy policy = new ReviewPhonePolicy(REVIEW_PHONE, REVIEW_CODE);

        assertThat(policy.isReviewPhone(REVIEW_PHONE)).isTrue();
        assertThat(policy.reviewCode()).isEqualTo(REVIEW_CODE);
        assertThat(policy.isReviewPhone("010-0000-0001")).isFalse();
        assertThat(policy.isReviewPhone("010-1234-5678")).isFalse();
        assertThat(policy.isReviewPhone(null)).isFalse();
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {"   "})
    @DisplayName("고정 인증번호가 비어 있으면 예약 번호도 일반 번호처럼 다룬다")
    void blankCodeDisablesException(String reviewCode) {
        ReviewPhonePolicy policy = new ReviewPhonePolicy(REVIEW_PHONE, reviewCode);

        assertThat(policy.isReviewPhone(REVIEW_PHONE)).isFalse();
        assertThatThrownBy(policy::reviewCode).isInstanceOf(IllegalStateException.class);
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {"010-1234-5678", "010-0001-0000", "01000000000", "010-0000-000"})
    @DisplayName("DB 유니크 예외 대역인 010-0000-XXXX 밖의 예약 번호는 기동 시점에 거부한다")
    void rejectsReviewPhoneOutsideReservedBlock(String reviewPhone) {
        assertThatThrownBy(() -> new ReviewPhonePolicy(reviewPhone, REVIEW_CODE))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @ParameterizedTest
    @ValueSource(strings = {"12345", "1234567", "abcdef"})
    @DisplayName("고정 인증번호는 확인 API와 같은 6자리 숫자만 허용한다")
    void rejectsCodeThatConfirmationCannotAccept(String reviewCode) {
        assertThatThrownBy(() -> new ReviewPhonePolicy(REVIEW_PHONE, reviewCode))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
