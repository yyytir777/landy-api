package com.landy.usecases.global.application.query;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class PageQueryTest {

    @ParameterizedTest
    @CsvSource({"-1,10", "0,0", "0,-1"})
    void rejectsInvalidInternalPagingInput(int pageIndex, int size) {
        assertThatThrownBy(() -> new PageQuery(pageIndex, size)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void computesZeroBasedOffsetWithoutIntegerOverflow() {
        assertThat(new PageQuery(0, 10).offset()).isZero();
        assertThat(new PageQuery(2, 20).offset()).isEqualTo(40L);
        assertThat(new PageQuery(Integer.MAX_VALUE, 100).offset()).isEqualTo(214_748_364_700L);
    }
}
