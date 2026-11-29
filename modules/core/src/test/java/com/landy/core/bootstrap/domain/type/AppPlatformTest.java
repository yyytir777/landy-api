package com.landy.core.bootstrap.domain.type;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Optional;

import org.junit.jupiter.api.Test;

class AppPlatformTest {

    @Test
    void fromReturnsEmptyForNullOrUnknown() {
        assertThat(AppPlatform.from(null)).isEqualTo(Optional.empty());
        assertThat(AppPlatform.from("windows")).isEqualTo(Optional.empty());
    }
}
