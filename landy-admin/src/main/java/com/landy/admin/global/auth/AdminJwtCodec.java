package com.landy.admin.global.auth;

import java.time.Clock;
import java.time.Instant;
import java.util.Date;
import java.util.UUID;

import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import io.jsonwebtoken.Claims;
import io.jsonwebtoken.ExpiredJwtException;
import io.jsonwebtoken.JwtBuilder;
import io.jsonwebtoken.JwtException;
import io.jsonwebtoken.Jwts;
import lombok.RequiredArgsConstructor;

import com.landy.admin.global.config.AdminClockConfig;
import com.landy.admin.global.exception.AdminErrorCode;
import com.landy.admin.global.exception.AdminException;

/**
 * 관리자 인증에 쓰는 사용자 access 토큰을 검증하고, 대리 로그인으로 사용자 API가 받아들일 토큰을 발급한다.
 *
 * <p>토큰 형식은 사용자 API와 공유하는 데이터 계약이다: HMAC 서명, {@code sub}=사용자 ID 문자열, {@code type}=ACCESS·REFRESH,
 * 초 단위 {@code iat}·{@code exp}, refresh에만 고유 {@code jti}. 검증은 허용 시각 오차 없이 관리자 Clock으로 만료를 판정하고,
 * 만료보다 용도·subject를 먼저 확인해 다른 용도의 만료 토큰을 만료로 오분류하지 않는다. 같은 입력에서 사용자 API와 같은 결과를
 * 내는지는 core와 대조하는 데이터 계약 테스트가 지킨다.
 */
@Component
@RequiredArgsConstructor
public class AdminJwtCodec {

    /** Authorization 헤더 접두사다. 대소문자와 공백까지 정확히 같아야 한다. */
    private static final String BEARER_PREFIX = "Bearer ";
    /** access/refresh를 구분하는 클레임 키다. */
    private static final String TYPE_CLAIM = "type";

    private static final String ACCESS_TYPE = "ACCESS";
    private static final String REFRESH_TYPE = "REFRESH";

    private final AdminJwtProperties properties;

    @Qualifier(AdminClockConfig.ADMIN_CLOCK) private final Clock clock;

    /**
     * Authorization 헤더에서 access 토큰을 꺼낸다. 헤더가 비었거나 {@code "Bearer "}로 시작하지 않으면 서명 검증·DB 조회 전에
     * ACCESS_TOKEN_MISSING으로 거절한다.
     */
    public String extractBearerToken(String authorizationHeader) {
        if (!StringUtils.hasText(authorizationHeader) || !authorizationHeader.startsWith(BEARER_PREFIX)) {
            throw AdminException.of(AdminErrorCode.ACCESS_TOKEN_MISSING);
        }
        return authorizationHeader.substring(BEARER_PREFIX.length()).trim();
    }

    /**
     * access 토큰의 서명·만료·용도를 검증하고 사용자 ID를 반환한다. 만료면 ACCESS_TOKEN_EXPIRED, 위·변조나 형식 오류, 빈 토큰,
     * refresh 토큰, 숫자가 아닌 subject는 ACCESS_TOKEN_INVALID다.
     */
    public Long parseAccessUserId(String accessToken) {
        try {
            Claims claims = Jwts.parser()
                    .verifyWith(properties.getSigningKey())
                    .clock(() -> Date.from(clock.instant()))
                    .build()
                    .parseSignedClaims(accessToken)
                    .getPayload();
            return toAccessUserId(claims);
        } catch (ExpiredJwtException e) {
            // 만료보다 용도·subject 계약을 먼저 검증해 wrong-type 토큰을 EXPIRED로 오분류하지 않는다.
            toAccessUserId(e.getClaims());
            throw AdminException.of(AdminErrorCode.ACCESS_TOKEN_EXPIRED);
        } catch (JwtException | IllegalArgumentException e) {
            throw AdminException.of(AdminErrorCode.ACCESS_TOKEN_INVALID);
        }
    }

    /**
     * 같은 사용자로 access·refresh 토큰을 발급하고 refresh 토큰의 서명된 만료 시각을 함께 돌려준다. refresh 저장과 대상 사용자
     * 확인은 호출 작업이 담당한다.
     */
    public AdminIssuedTokens issue(Long userId) {
        String accessToken = buildToken(userId, ACCESS_TYPE, properties.getAccessTokenValidity());
        String refreshToken = buildToken(userId, REFRESH_TYPE, properties.getRefreshTokenValidity());
        return new AdminIssuedTokens(accessToken, refreshToken, expiresAt(refreshToken));
    }

    private String buildToken(Long userId, String type, long validityMillis) {
        Instant issuedAt = clock.instant();
        // 클레임 순서(sub, type, iat, exp, jti)까지 사용자 API와 같아 같은 시각의 access 토큰은 바이트 단위로 같다.
        JwtBuilder builder = Jwts.builder()
                .subject(userId.toString())
                .claim(TYPE_CLAIM, type)
                .issuedAt(Date.from(issuedAt))
                .expiration(Date.from(issuedAt.plusMillis(validityMillis)));
        if (REFRESH_TYPE.equals(type)) {
            // NumericDate(iat/exp)는 초 단위이므로 고정 시각에서도 회전 토큰을 구분할 고유 jti가 필요하다.
            builder.id(UUID.randomUUID().toString());
        }
        return builder.signWith(properties.getSigningKey()).compact();
    }

    private Instant expiresAt(String token) {
        return Jwts.parser()
                .verifyWith(properties.getSigningKey())
                .clock(() -> Date.from(clock.instant()))
                .build()
                .parseSignedClaims(token)
                .getPayload()
                .getExpiration()
                .toInstant();
    }

    private static Long toAccessUserId(Claims claims) {
        try {
            if (!ACCESS_TYPE.equals(claims.get(TYPE_CLAIM, String.class))) {
                throw AdminException.of(AdminErrorCode.ACCESS_TOKEN_INVALID);
            }
            return Long.parseLong(claims.getSubject());
        } catch (JwtException | IllegalArgumentException e) {
            // 만료 토큰의 claims도 get(..., String.class)에서 RequiredTypeException을 던질 수 있다. catch 블록 안에서 생긴
            // 예외는 바깥의 후속 catch가 받지 못하므로 여기서 공통 계약으로 정규화한다.
            throw AdminException.of(AdminErrorCode.ACCESS_TOKEN_INVALID);
        }
    }
}
