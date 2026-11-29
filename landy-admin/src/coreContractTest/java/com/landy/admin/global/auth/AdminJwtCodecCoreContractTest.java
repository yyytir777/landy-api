package com.landy.admin.global.auth;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.util.Base64;
import java.util.Date;
import java.util.UUID;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.stream.Stream;

import javax.crypto.SecretKey;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import io.jsonwebtoken.Claims;
import io.jsonwebtoken.JwtBuilder;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;

import com.landy.admin.global.exception.AdminException;
import com.landy.core.auth.application.dto.JwtPayload;
import com.landy.core.auth.domain.type.TokenType;
import com.landy.core.auth.infra.jwt.JwtUtils;
import com.landy.usecases.global.exception.BusinessException;

/**
 * 관리자 토큰 코덱과 사용자 API(core {@code JwtUtils})가 같은 토큰 형식을 쓰는지 고정 키·고정 Clock으로 대조한다.
 *
 * <p>관리자는 사용자 토큰으로 인증하고 대리 로그인으로 사용자 API가 받을 토큰을 발급하므로, 서로 발급한 토큰을 받아들이고 같은
 * 토큰에 같은 판정(사용자 ID 또는 오류 코드 이름)을 내야 한다. 로직은 공유하지 않으므로 jjwt 사용법이나 core 규칙이 바뀌면
 * 이 데이터 계약 검증이 먼저 알린다.
 */
class AdminJwtCodecCoreContractTest {

    private static final String SECRET = "asdfarqwfnvlqbviqhfilkasfljwalhbv";
    private static final SecretKey KEY = Keys.hmacShaKeyFor(SECRET.getBytes(StandardCharsets.UTF_8));
    private static final long ACCESS_VALIDITY = Duration.ofMinutes(30).toMillis();
    private static final long REFRESH_VALIDITY = Duration.ofDays(60).toMillis();
    /** 밀리초가 있는 발급 시각으로 초 단위 NumericDate 절삭까지 대조한다. */
    private static final Instant ISSUED_AT = Instant.parse("2026-08-28T03:15:42.789Z");

    private static final Instant ACCESS_EXPIRES_AT = Instant.parse("2026-08-28T03:45:42Z");

    @Test
    void accessTokensIssuedAtTheSameInstantAreByteIdentical() {
        String adminAccess = admin(ISSUED_AT).issue(42L).accessToken();
        String coreAccess = core(ISSUED_AT).getAccessToken(JwtPayload.of(42L));

        assertThat(adminAccess).isEqualTo(coreAccess);
    }

    @Test
    void refreshTokensDifferOnlyInTheirUniqueId() {
        AdminIssuedTokens adminTokens = admin(ISSUED_AT).issue(42L);
        JwtUtils core = core(ISSUED_AT);
        String coreRefresh = core.getRefreshToken(JwtPayload.of(42L));

        String[] adminParts = adminTokens.refreshToken().split("\\.");
        String[] coreParts = coreRefresh.split("\\.");
        assertThat(decode(adminParts[0])).isEqualTo(decode(coreParts[0]));
        String adminJti = claims(adminTokens.refreshToken()).getId();
        String coreJti = claims(coreRefresh).getId();
        assertThat(UUID.fromString(adminJti).toString()).isEqualTo(adminJti);
        assertThat(decode(adminParts[1]).replace(adminJti, "{jti}"))
                .isEqualTo(decode(coreParts[1]).replace(coreJti, "{jti}"));
        assertThat(adminTokens.refreshTokenExpiresAt())
                .isEqualTo(core.getExpiration(adminTokens.refreshToken()).toInstant())
                .isEqualTo(core.getExpiration(coreRefresh).toInstant());
    }

    @Test
    void eachSideAcceptsTheTokensTheOtherIssued() {
        AdminIssuedTokens adminTokens = admin(ISSUED_AT).issue(7L);
        JwtUtils core = core(ISSUED_AT);

        assertThat(core.parseUserId(adminTokens.accessToken(), TokenType.ACCESS))
                .isEqualTo(7L);
        assertThat(core.parseUserId(adminTokens.refreshToken(), TokenType.REFRESH))
                .isEqualTo(7L);
        assertThat(admin(ISSUED_AT).parseAccessUserId(core.getAccessToken(JwtPayload.of(7L))))
                .isEqualTo(7L);
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("parseScenarios")
    void parsingTheSameTokenAtTheSameInstantGivesTheSameOutcome(
            String scenario, Supplier<String> token, Instant parsedAt, String expected) {
        String issued = token.get();

        String adminOutcome = outcome(() -> admin(parsedAt).parseAccessUserId(issued));
        String coreOutcome = outcome(() -> core(parsedAt).parseUserId(issued, TokenType.ACCESS));

        assertThat(adminOutcome).isEqualTo(coreOutcome).isEqualTo(expected);
    }

    static Stream<Arguments> parseScenarios() {
        Supplier<String> adminAccess = () -> admin(ISSUED_AT).issue(5L).accessToken();
        Supplier<String> coreAccess = () -> core(ISSUED_AT).getAccessToken(JwtPayload.of(5L));
        Supplier<String> adminRefresh = () -> admin(ISSUED_AT).issue(5L).refreshToken();
        Instant afterRefreshExpiry = ISSUED_AT.plus(Duration.ofDays(61));
        return Stream.of(
                scenario("관리자가 발급한 access", adminAccess, ISSUED_AT, "5"),
                scenario("사용자 API가 발급한 access", coreAccess, ISSUED_AT, "5"),
                scenario("만료 시각과 같은 순간(허용 오차 0)", adminAccess, ACCESS_EXPIRES_AT, "5"),
                scenario("만료 1ms 뒤", adminAccess, ACCESS_EXPIRES_AT.plusMillis(1), "ACCESS_TOKEN_EXPIRED"),
                scenario("만료된 사용자 API access", coreAccess, ACCESS_EXPIRES_AT.plusSeconds(1), "ACCESS_TOKEN_EXPIRED"),
                scenario("refresh 토큰", adminRefresh, ISSUED_AT, "ACCESS_TOKEN_INVALID"),
                scenario("만료된 refresh 토큰", adminRefresh, afterRefreshExpiry, "ACCESS_TOKEN_INVALID"),
                scenario(
                        "서명 위·변조",
                        () -> {
                            String t = adminAccess.get();
                            return t.substring(0, t.length() - 2) + (t.endsWith("a") ? "b" : "a");
                        },
                        ISSUED_AT,
                        "ACCESS_TOKEN_INVALID"),
                scenario(
                        "다른 키로 서명",
                        () -> signed(
                                Keys.hmacShaKeyFor(
                                        "another-secret-key-another-secret-key".getBytes(StandardCharsets.UTF_8)),
                                builder -> builder.subject("5").claim("type", "ACCESS")),
                        ISSUED_AT,
                        "ACCESS_TOKEN_INVALID"),
                scenario(
                        "숫자가 아닌 subject",
                        () -> signed(KEY, builder -> builder.subject("five").claim("type", "ACCESS")),
                        ISSUED_AT,
                        "ACCESS_TOKEN_INVALID"),
                scenario(
                        "subject 없음",
                        () -> signed(KEY, builder -> builder.claim("type", "ACCESS")),
                        ISSUED_AT,
                        "ACCESS_TOKEN_INVALID"),
                scenario(
                        "type 없음",
                        () -> signed(KEY, builder -> builder.subject("5")),
                        ISSUED_AT,
                        "ACCESS_TOKEN_INVALID"),
                scenario(
                        "소문자 type",
                        () -> signed(KEY, builder -> builder.subject("5").claim("type", "access")),
                        ISSUED_AT,
                        "ACCESS_TOKEN_INVALID"),
                scenario(
                        "만료된 토큰의 숫자 type",
                        () -> signed(KEY, builder -> builder.subject("5").claim("type", 123)),
                        ACCESS_EXPIRES_AT.plusSeconds(1),
                        "ACCESS_TOKEN_INVALID"),
                scenario(
                        "만료된 토큰의 숫자가 아닌 subject",
                        () -> signed(KEY, builder -> builder.subject("five").claim("type", "ACCESS")),
                        ACCESS_EXPIRES_AT.plusSeconds(1),
                        "ACCESS_TOKEN_INVALID"),
                scenario(
                        "서명 없는 토큰",
                        () -> Jwts.builder()
                                .subject("5")
                                .claim("type", "ACCESS")
                                .expiration(Date.from(ACCESS_EXPIRES_AT))
                                .compact(),
                        ISSUED_AT,
                        "ACCESS_TOKEN_INVALID"),
                scenario("JWT가 아닌 문자열", () -> "not-a-jwt", ISSUED_AT, "ACCESS_TOKEN_INVALID"),
                scenario("빈 문자열", () -> "", ISSUED_AT, "ACCESS_TOKEN_INVALID"),
                scenario("null", () -> null, ISSUED_AT, "ACCESS_TOKEN_INVALID"));
    }

    private static Arguments scenario(String name, Supplier<String> token, Instant parsedAt, String expected) {
        return Arguments.of(name, token, parsedAt, expected);
    }

    /** 사용자 API가 발급하는 시각·만료로 claim 일부만 바꾼 토큰을 만든다. */
    private static String signed(SecretKey key, Function<JwtBuilder, JwtBuilder> claims) {
        return claims.apply(Jwts.builder())
                .issuedAt(Date.from(ISSUED_AT))
                .expiration(Date.from(ACCESS_EXPIRES_AT))
                .signWith(key)
                .compact();
    }

    /** 사용자 ID 또는 양쪽이 공유하는 오류 코드 이름. 예상하지 못한 예외는 타입 이름으로 드러낸다. */
    private static String outcome(Supplier<Long> parse) {
        try {
            return String.valueOf(parse.get());
        } catch (AdminException exception) {
            return exception.getErrorCode().name();
        } catch (BusinessException exception) {
            return exception.getErrorCode().name();
        } catch (RuntimeException exception) {
            return exception.getClass().getName();
        }
    }

    private static AdminJwtCodec admin(Instant now) {
        return new AdminJwtCodec(
                new AdminJwtProperties(SECRET, ACCESS_VALIDITY, REFRESH_VALIDITY),
                Clock.fixed(now, ZoneId.of("Asia/Seoul")));
    }

    private static JwtUtils core(Instant now) {
        return new JwtUtils(SECRET, ACCESS_VALIDITY, REFRESH_VALIDITY, Clock.fixed(now, ZoneId.of("Asia/Seoul")));
    }

    private static Claims claims(String token) {
        return Jwts.parser()
                .verifyWith(KEY)
                .clock(() -> Date.from(ISSUED_AT))
                .build()
                .parseSignedClaims(token)
                .getPayload();
    }

    private static String decode(String base64Url) {
        return new String(Base64.getUrlDecoder().decode(base64Url), StandardCharsets.UTF_8);
    }
}
