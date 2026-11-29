package com.landy.core.auth.infra.jwt;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Date;
import java.util.function.Supplier;
import java.util.stream.Stream;

import javax.crypto.SecretKey;

import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;

import com.landy.core.auth.application.dto.JwtPayload;
import com.landy.core.auth.domain.type.TokenType;
import com.landy.usecases.global.exception.BusinessException;
import com.landy.usecases.global.exception.ErrorCode;

class JwtUtilsTest {

    private static final String SECRET = "test-secret-key-test-secret-key-1234567890";
    private static final long ONE_MINUTE = 60_000L;

    private static final JwtUtils JWT_UTILS = new JwtUtils(SECRET, ONE_MINUTE, ONE_MINUTE, Clock.systemUTC());

    @Test
    @DisplayName("access 토큰을 발급하고 같은 type으로 파싱하면 userId가 복원된다")
    void parseUserId_validAccessToken_returnsUserId() {
        String token = JWT_UTILS.getAccessToken(JwtPayload.of(42L));

        Long userId = JWT_UTILS.parseUserId(token, TokenType.ACCESS);

        assertThat(userId).isEqualTo(42L);
    }

    @Test
    @DisplayName("같은 시각에 연속 발급한 refresh 토큰도 고유 jti로 구분된다")
    void getRefreshToken_fixedClock_issuesDistinctTokens() {
        Clock fixedClock = Clock.fixed(Instant.parse("2026-08-28T00:00:00Z"), ZoneOffset.UTC);
        JwtUtils fixedIssuer = new JwtUtils(SECRET, ONE_MINUTE, ONE_MINUTE, fixedClock);

        String first = fixedIssuer.getRefreshToken(JwtPayload.of(1L));
        String second = fixedIssuer.getRefreshToken(JwtPayload.of(1L));

        assertThat(first).isNotEqualTo(second);
        assertThat(fixedIssuer.parseUserId(first, TokenType.REFRESH)).isEqualTo(1L);
        assertThat(fixedIssuer.parseUserId(second, TokenType.REFRESH)).isEqualTo(1L);
    }

    @Test
    @DisplayName("refresh token은 설정된 60일 inactivity TTL로 발급할 수 있다")
    void getRefreshToken_sixtyDayValidity_setsExpiration() {
        Instant issuedAt = Instant.parse("2026-08-28T00:00:00Z");
        long sixtyDaysMillis = Duration.ofDays(60).toMillis();
        JwtUtils sixtyDayIssuer =
                new JwtUtils(SECRET, ONE_MINUTE, sixtyDaysMillis, Clock.fixed(issuedAt, ZoneOffset.UTC));

        String refreshToken = sixtyDayIssuer.getRefreshToken(JwtPayload.of(1L));

        assertThat(sixtyDayIssuer.getExpiration(refreshToken).toInstant())
                .isEqualTo(issuedAt.plus(Duration.ofDays(60)));
    }

    @ParameterizedTest(name = "{argumentSetName}")
    @MethodSource("invalidTokens")
    @DisplayName("용도가 다르거나 위·변조·형식 오류가 있는 토큰은 ACCESS_TOKEN_INVALID를 던진다")
    void parseUserId_invalidToken_throwsAccessTokenInvalid(Supplier<String> token, TokenType expectedType) {
        assertErrorCode(() -> JWT_UTILS.parseUserId(token.get(), expectedType), ErrorCode.ACCESS_TOKEN_INVALID);
    }

    static Stream<Arguments> invalidTokens() {
        return Stream.of(
                invalidToken(
                        "access 토큰을 refresh 용도로 파싱",
                        () -> JWT_UTILS.getAccessToken(JwtPayload.of(1L)),
                        TokenType.REFRESH),
                invalidToken(
                        "위·변조된 토큰",
                        () -> {
                            String t = JWT_UTILS.getRefreshToken(JwtPayload.of(1L));
                            return t.substring(0, t.length() - 2) + (t.endsWith("a") ? "b" : "a");
                        },
                        TokenType.REFRESH),
                invalidToken(
                        "만료된 refresh 토큰을 access 용도로",
                        () -> expiredIssuer().getRefreshToken(JwtPayload.of(1L)),
                        TokenType.ACCESS),
                invalidToken(
                        "만료된 access 토큰을 refresh 용도로",
                        () -> expiredIssuer().getAccessToken(JwtPayload.of(1L)),
                        TokenType.REFRESH),
                invalidToken(
                        "만료 토큰의 type claim 형식 오류는 raw JWT 예외 대신 INVALID",
                        () -> expiredTokenWithTypeClaim(123),
                        TokenType.ACCESS),
                invalidToken("subject가 숫자가 아닌 토큰", () -> tokenWithSubject("not-a-number"), TokenType.ACCESS));
    }

    @Test
    @DisplayName("만료된 access 토큰은 ACCESS_TOKEN_EXPIRED를 던진다")
    void parseUserId_expiredAccessToken_throwsAccessTokenExpired() {
        String expired = expiredIssuer().getAccessToken(JwtPayload.of(1L));

        assertErrorCode(() -> JWT_UTILS.parseUserId(expired, TokenType.ACCESS), ErrorCode.ACCESS_TOKEN_EXPIRED);
    }

    @Test
    @DisplayName("만료된 refresh 토큰은 REFRESH_TOKEN_EXPIRED를 던진다")
    void parseUserId_expiredRefreshToken_throwsRefreshTokenExpired() {
        String expired = expiredIssuer().getRefreshToken(JwtPayload.of(1L));

        assertErrorCode(() -> JWT_UTILS.parseUserId(expired, TokenType.REFRESH), ErrorCode.REFRESH_TOKEN_EXPIRED);
    }

    private static Arguments invalidToken(String name, Supplier<String> token, TokenType expectedType) {
        return Arguments.argumentSet(name, token, expectedType);
    }

    private static void assertErrorCode(ThrowingCallable call, ErrorCode expected) {
        assertThatThrownBy(call)
                .isInstanceOf(BusinessException.class)
                .extracting(e -> ((BusinessException) e).getErrorCode())
                .isEqualTo(expected);
    }

    private static JwtUtils expiredIssuer() {
        return new JwtUtils(SECRET, -ONE_MINUTE, -ONE_MINUTE, Clock.systemUTC());
    }

    private static String expiredTokenWithTypeClaim(Object typeClaim) {
        SecretKey key = Keys.hmacShaKeyFor(SECRET.getBytes(StandardCharsets.UTF_8));
        Instant now = Instant.now();
        return Jwts.builder()
                .subject("1")
                .claim("type", typeClaim)
                .issuedAt(Date.from(now.minus(Duration.ofMinutes(2))))
                .expiration(Date.from(now.minus(Duration.ofMinutes(1))))
                .signWith(key)
                .compact();
    }

    private static String tokenWithSubject(String subject) {
        SecretKey key = Keys.hmacShaKeyFor(SECRET.getBytes(StandardCharsets.UTF_8));
        return Jwts.builder()
                .subject(subject)
                .claim("type", TokenType.ACCESS.name())
                .issuedAt(new Date())
                .expiration(new Date(System.currentTimeMillis() + ONE_MINUTE))
                .signWith(key)
                .compact();
    }
}
