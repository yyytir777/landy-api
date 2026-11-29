package com.landy.core.user.domain.entity;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.landy.core.user.domain.type.OAuthProvider;
import com.landy.core.user.domain.type.UserStatus;

class UserTest {

    @Test
    @DisplayName("유저를 처음 생성하면 전화번호가 있어도 DRAFT 상태다")
    void newUserStartsPending() {
        User user = User.builder()
                .provider(OAuthProvider.KAKAO)
                .email("user1@example.com")
                .phone("010-1234-5678")
                .build();

        assertThat(user.getUserStatus()).isEqualTo(UserStatus.DRAFT);
        assertThat(user.isPhoneVerified()).isFalse();
    }
}
