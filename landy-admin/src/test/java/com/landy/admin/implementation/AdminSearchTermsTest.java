package com.landy.admin.implementation;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class AdminSearchTermsTest {

    @Test
    void wildcardAndEscapeCharactersAreLiteralAndTextSearchIgnoresCaseAndOuterWhitespace() {
        assertThat(AdminSearchTerms.textPattern("  LANDY_%!  ")).isEqualTo("%landy!_!%!!%");
        assertThat(AdminSearchTerms.textPattern(" ")).isNull();
        assertThat(AdminSearchTerms.textPattern(null)).isNull();
    }

    @Test
    void phoneSearchAcceptsFormattedDigitsWithoutTreatingDigitsInsideNamesOrEmailsAsPhoneSearch() {
        assertThat(AdminSearchTerms.phonePattern(" 010 (1234)-5678 ")).isEqualTo("%01012345678%");
        assertThat(AdminSearchTerms.phonePattern("+82 10-1234-5678")).isEqualTo("%821012345678%");
        assertThat(AdminSearchTerms.phonePattern("room101")).isNull();
        assertThat(AdminSearchTerms.phonePattern("user123@example.com")).isNull();
        assertThat(AdminSearchTerms.phonePattern(" - () ")).isNull();
    }

    @Test
    void exactIdDoesNotBecomePrefixSearchAndOutOfRangeNumbersRemainSafeTextSearch() {
        assertThat(AdminSearchTerms.exactId(" 123 ")).isEqualTo(123L);
        assertThat(AdminSearchTerms.exactId("0")).isNull();
        assertThat(AdminSearchTerms.exactId("-1")).isNull();
        assertThat(AdminSearchTerms.exactId("123x")).isNull();
        assertThat(AdminSearchTerms.exactId("9223372036854775808")).isNull();
    }
}
