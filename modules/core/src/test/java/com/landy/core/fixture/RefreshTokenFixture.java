package com.landy.core.fixture;

import java.time.LocalDateTime;

import org.springframework.beans.BeanUtils;

import com.landy.core.auth.domain.entity.RefreshToken;

/** 운영 발급은 native upsert로 행을 만들고 엔티티 생성 API를 두지 않으므로, 테스트 엔티티만 반사로 채운다. */
public final class RefreshTokenFixture {

    private RefreshTokenFixture() {}

    public static RefreshToken create(Long userId, String tokenValue, LocalDateTime expiresAt) {
        RefreshToken token = BeanUtils.instantiateClass(RefreshToken.class);
        FixtureReflectionSupport.setField(token, "userId", userId);
        FixtureReflectionSupport.setField(token, "tokenValue", tokenValue);
        FixtureReflectionSupport.setField(token, "expiresAt", expiresAt);
        return token;
    }
}
