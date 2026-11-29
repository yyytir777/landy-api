package com.landy.core.rental.domain.vo;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class MoneyTest {

    @Test
    @DisplayName("0과 상한은 허용한다")
    void acceptsZeroAndUpperBound() {
        assertThat(new Money(0L).won()).isZero();
        assertThat(new Money(Money.MAX_WON).won()).isEqualTo(Money.MAX_WON);
    }

    @ParameterizedTest
    @ValueSource(longs = {-1L, Money.MAX_WON + 1, Long.MAX_VALUE})
    @DisplayName("음수와 상한 초과는 거부한다")
    void rejectsNegativeAndAboveUpperBound(long won) {
        assertThatThrownBy(() -> new Money(won)).isInstanceOf(IllegalArgumentException.class);
    }
}
