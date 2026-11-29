package com.landy.admin.implementation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.Date;
import java.util.Optional;

import org.junit.jupiter.api.Test;
import org.mockito.InOrder;

import io.jsonwebtoken.Claims;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;

import com.landy.admin.domain.entity.AdminUserAccount;
import com.landy.admin.global.auth.AdminIssuedTokens;
import com.landy.admin.global.auth.AdminJwtCodec;
import com.landy.admin.global.auth.AdminJwtProperties;
import com.landy.admin.global.exception.AdminErrorCode;
import com.landy.admin.global.exception.AdminException;
import com.landy.admin.infra.persistence.AdminRefreshTokenRepository;
import com.landy.admin.infra.persistence.AdminUserAccountRepository;

/** 대리 로그인이 사용자 로그인과 같은 순서·값으로 refresh 토큰을 저장하는지 확인한다. 실제 SQL은 PostgreSQL 테스트가 본다. */
class AdminImpersonationTokenIssuerTest {

    private static final String KEY = "asdfarqwfnvlqbviqhfilkasfljwalhbv";
    private static final ZoneId SEOUL = ZoneId.of("Asia/Seoul");
    private static final Instant NOW = Instant.parse("2026-10-01T01:00:00Z");
    private static final Clock CLOCK = Clock.fixed(NOW, SEOUL);

    private final AdminUserAccountRepository accounts = mock(AdminUserAccountRepository.class);
    private final AdminRefreshTokenRepository refreshTokens = mock(AdminRefreshTokenRepository.class);

    @Test
    void refreshTokenIsStoredWithSeoulExpiryAfterLockingTheActiveUser() {
        when(accounts.lockActive(5L)).thenReturn(Optional.of(mock(AdminUserAccount.class)));

        AdminIssuedTokens issued = issuer(600_000L, 30_000_000L).issue(5L);

        InOrder order = inOrder(accounts, refreshTokens);
        order.verify(accounts).lockActive(5L);
        order.verify(refreshTokens)
                .upsertActiveToken(
                        5L, issued.refreshToken(), LocalDateTime.ofInstant(NOW.plusMillis(30_000_000L), SEOUL));
        Claims refresh = claims(issued.refreshToken());
        assertThat(refresh.getSubject()).isEqualTo("5");
        assertThat(refresh.get("type", String.class)).isEqualTo("REFRESH");
        assertThat(claims(issued.accessToken()).get("type", String.class)).isEqualTo("ACCESS");
    }

    @Test
    void userDeletedBeforeTheLockIsRejectedWithoutStoringTheToken() {
        when(accounts.lockActive(5L)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> issuer(600_000L, 30_000_000L).issue(5L))
                .isInstanceOf(AdminException.class)
                .extracting("errorCode")
                .isEqualTo(AdminErrorCode.USER_NOT_FOUND);
        verifyNoInteractions(refreshTokens);
    }

    @Test
    void refreshTokenAlreadyAtExpiryIsNotStoredLikeTheUserLogin() {
        // 서명된 exp가 발급 시각과 같으면 사용자 로그인도 저장을 건너뛴다. 잠금도 잡지 않는다.
        AdminIssuedTokens issued = issuer(600_000L, 0L).issue(5L);

        assertThat(issued.refreshTokenExpiresAt()).isEqualTo(NOW);
        verifyNoInteractions(accounts, refreshTokens);
    }

    private AdminImpersonationTokenIssuer issuer(long accessValidity, long refreshValidity) {
        AdminJwtCodec codec = new AdminJwtCodec(new AdminJwtProperties(KEY, accessValidity, refreshValidity), CLOCK);
        return new AdminImpersonationTokenIssuer(codec, accounts, refreshTokens, CLOCK);
    }

    private static Claims claims(String token) {
        return Jwts.parser()
                .verifyWith(Keys.hmacShaKeyFor(KEY.getBytes(StandardCharsets.UTF_8)))
                .clock(() -> Date.from(NOW))
                .build()
                .parseSignedClaims(token)
                .getPayload();
    }
}
