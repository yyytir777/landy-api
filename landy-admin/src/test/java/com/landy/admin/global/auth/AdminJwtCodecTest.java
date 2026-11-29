package com.landy.admin.global.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.util.Date;

import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

import io.jsonwebtoken.Claims;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.WeakKeyException;

import com.landy.admin.global.exception.AdminErrorCode;
import com.landy.admin.global.exception.AdminException;

/** 관리자 토큰 검증·발급 규칙을 고정한다. 사용자 API와 같은 결과인지는 coreContractTest가 core와 직접 대조한다. */
class AdminJwtCodecTest {

    private static final String SECRET = "asdfarqwfnvlqbviqhfilkasfljwalhbv";
    private static final long ACCESS_VALIDITY = Duration.ofMinutes(10).toMillis();
    private static final long REFRESH_VALIDITY = Duration.ofDays(60).toMillis();
    private static final Instant ISSUED_AT = Instant.parse("2026-08-28T00:00:00.400Z");
    private static final AdminJwtProperties PROPERTIES =
            new AdminJwtProperties(SECRET, ACCESS_VALIDITY, REFRESH_VALIDITY);

    private final AdminJwtCodec issuer = codecAt(ISSUED_AT);

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {" ", "token", "bearer token", "Bearer", "BEARER token", "Basic dXNlcg=="})
    void headerWithoutTheExactBearerPrefixIsMissingBeforeAnyVerification(String header) {
        assertErrorCode(() -> issuer.extractBearerToken(header), AdminErrorCode.ACCESS_TOKEN_MISSING);
    }

    @Test
    void bearerTokenIsTrimmedAfterThePrefix() {
        assertThat(issuer.extractBearerToken("Bearer  abc.def.ghi ")).isEqualTo("abc.def.ghi");
        assertThat(issuer.extractBearerToken("Bearer  ")).isEmpty();
    }

    @Test
    void issuedAccessTokenCarriesTheSharedClaimsAndParsesBackToTheUser() {
        AdminIssuedTokens tokens = issuer.issue(42L);

        Claims access = claims(tokens.accessToken());
        assertThat(access.getSubject()).isEqualTo("42");
        assertThat(access.get("type", String.class)).isEqualTo("ACCESS");
        assertThat(access.getId()).isNull();
        // NumericDate는 초 단위다.
        assertThat(access.getIssuedAt().toInstant()).isEqualTo(Instant.parse("2026-08-28T00:00:00Z"));
        assertThat(access.getExpiration().toInstant()).isEqualTo(Instant.parse("2026-08-28T00:10:00Z"));
        assertThat(issuer.parseAccessUserId(tokens.accessToken())).isEqualTo(42L);
    }

    @Test
    void refreshTokensAreDistinctAtTheSameInstantAndReportTheSignedExpiry() {
        AdminIssuedTokens first = issuer.issue(7L);
        AdminIssuedTokens second = issuer.issue(7L);

        Claims refresh = claims(first.refreshToken());
        assertThat(refresh.get("type", String.class)).isEqualTo("REFRESH");
        assertThat(refresh.getSubject()).isEqualTo("7");
        assertThat(refresh.getId())
                .isNotBlank()
                .isNotEqualTo(claims(second.refreshToken()).getId());
        assertThat(first.refreshToken()).isNotEqualTo(second.refreshToken());
        assertThat(first.accessToken()).isEqualTo(second.accessToken());
        assertThat(first.refreshTokenExpiresAt())
                .isEqualTo(refresh.getExpiration().toInstant())
                .isEqualTo(Instant.parse("2026-10-27T00:00:00Z"));
    }

    @Test
    void expiryIsJudgedWithoutClockSkewOnTheAdminClock() {
        String token = issuer.issue(1L).accessToken();
        Instant expiresAt = claims(token).getExpiration().toInstant();

        assertThat(codecAt(expiresAt).parseAccessUserId(token)).isEqualTo(1L);
        assertErrorCode(
                () -> codecAt(expiresAt.plusMillis(1)).parseAccessUserId(token), AdminErrorCode.ACCESS_TOKEN_EXPIRED);
    }

    @Test
    void refreshTokenIsNotAnAccessTokenEvenAfterItExpires() {
        String refresh = issuer.issue(1L).refreshToken();

        assertErrorCode(() -> issuer.parseAccessUserId(refresh), AdminErrorCode.ACCESS_TOKEN_INVALID);
        assertErrorCode(
                () -> codecAt(ISSUED_AT.plus(Duration.ofDays(61))).parseAccessUserId(refresh),
                AdminErrorCode.ACCESS_TOKEN_INVALID);
    }

    @Test
    void tamperedMalformedEmptyAndForeignTokensAreInvalid() {
        String token = issuer.issue(1L).accessToken();
        String tampered = token.substring(0, token.length() - 2) + (token.endsWith("a") ? "b" : "a");
        AdminJwtCodec foreign = new AdminJwtCodec(
                new AdminJwtProperties("another-secret-key-another-secret-key", ACCESS_VALIDITY, REFRESH_VALIDITY),
                Clock.fixed(ISSUED_AT, ZoneId.of("Asia/Seoul")));

        for (String invalid :
                new String[] {tampered, "not-a-jwt", "", null, foreign.issue(1L).accessToken()}) {
            assertErrorCode(() -> issuer.parseAccessUserId(invalid), AdminErrorCode.ACCESS_TOKEN_INVALID);
        }
    }

    @Test
    void nonNumericSubjectIsInvalid() {
        String token = Jwts.builder()
                .subject("not-a-number")
                .claim("type", "ACCESS")
                .issuedAt(Date.from(ISSUED_AT))
                .expiration(Date.from(ISSUED_AT.plusSeconds(60)))
                .signWith(PROPERTIES.getSigningKey())
                .compact();

        assertErrorCode(() -> issuer.parseAccessUserId(token), AdminErrorCode.ACCESS_TOKEN_INVALID);
    }

    @Test
    void signingKeyShorterThanTheHmacMinimumFailsLikeTheUserApi() {
        assertThatThrownBy(() -> new AdminJwtProperties("short-secret", ACCESS_VALIDITY, REFRESH_VALIDITY))
                .isInstanceOf(WeakKeyException.class);
    }

    private static AdminJwtCodec codecAt(Instant now) {
        return new AdminJwtCodec(PROPERTIES, Clock.fixed(now, ZoneId.of("Asia/Seoul")));
    }

    private static Claims claims(String token) {
        return Jwts.parser()
                .verifyWith(PROPERTIES.getSigningKey())
                .clock(() -> Date.from(ISSUED_AT))
                .build()
                .parseSignedClaims(token)
                .getPayload();
    }

    private static void assertErrorCode(ThrowingCallable call, AdminErrorCode expected) {
        assertThatThrownBy(call)
                .isInstanceOf(AdminException.class)
                .extracting(e -> ((AdminException) e).getErrorCode())
                .isEqualTo(expected);
    }
}
