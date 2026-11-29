package com.landy.core.rental.contact.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

import com.landy.core.rental.contact.domain.vo.ManagementContactDetails;
import com.landy.usecases.global.exception.BusinessException;
import com.landy.usecases.global.exception.ErrorCode;

class ManagementContactDetailsTest {
    @ParameterizedTest
    @CsvSource({
        "02-1234-5678,0212345678",
        "1588-1234,15881234",
        "010 (1234) 5678,01012345678",
        "+82 2 1234 5678,+82212345678"
    })
    void preservesDialableSyntaxWithoutRequiringMobileNumber(String input, String normalized) {
        assertThat(ManagementContactDetails.of("  업체  ", input, "  ", null))
                .isEqualTo(new ManagementContactDetails("업체", normalized, null, null));
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(
            strings = {
                "12",
                "+1234567890123456",
                "tel:0212345678",
                "010;1234",
                "010,1234",
                "010#1234",
                "010*1234",
                "010x1234",
                "１２３４",
                "02%201234"
            })
    void rejectsUnsupportedDialCharactersInsteadOfSilentlyStrippingThem(String phone) {
        assertInvalid(() -> ManagementContactDetails.of("업체", phone, null, null));
    }

    @Test
    void textLimitsCountUnicodeCodePointsAndOptionalWhitespaceClears() {
        String oneHundred = "😀".repeat(100);
        ManagementContactDetails valid =
                ManagementContactDetails.of(oneHundred, "+123456789012345", "전".repeat(40), "메".repeat(1000));
        assertThat(valid.name()).isEqualTo(oneHundred);
        assertInvalid(() -> ManagementContactDetails.of(oneHundred + "가", "1588", null, null));
        assertInvalid(() -> ManagementContactDetails.of("  ", "1588", null, null));
        assertInvalid(() -> ManagementContactDetails.of("업체", "1588", "전".repeat(41), null));
        assertInvalid(() -> ManagementContactDetails.of("업체", "1588", null, "메".repeat(1001)));
        assertInvalid(() -> ManagementContactDetails.of("업체\0", "1588", null, null));
        assertThat(ManagementContactDetails.of("업체", "1588", "\t", "\n").memo()).isNull();
    }

    private void assertInvalid(Runnable operation) {
        assertThatThrownBy(operation::run)
                .isInstanceOf(BusinessException.class)
                .extracting("errorCode")
                .isEqualTo(ErrorCode.REQUEST_BODY_INVALID);
    }
}
