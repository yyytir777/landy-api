package com.landy.core.auth.infra.jwt;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.util.Date;
import java.util.UUID;

import javax.crypto.SecretKey;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import io.jsonwebtoken.Claims;
import io.jsonwebtoken.ExpiredJwtException;
import io.jsonwebtoken.Jws;
import io.jsonwebtoken.JwtException;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import lombok.extern.slf4j.Slf4j;

import com.landy.core.auth.application.dto.JwtPayload;
import com.landy.core.auth.domain.type.TokenType;
import com.landy.usecases.global.exception.BusinessException;
import com.landy.usecases.global.exception.ErrorCode;

@Slf4j
@Component
public class JwtUtils {

    /** access/refresh를 구분하는 클레임 키. {@link TokenType} 이름을 값으로 갖는다. */
    private static final String TYPE_CLAIM = "type";

    private final SecretKey key;
    private final long accessTokenValidity;
    private final long refreshTokenValidity;
    private final Clock clock;

    public JwtUtils(
            @Value("${jwt.key}") String key,
            @Value("${jwt.access}") long accessTokenValidity,
            @Value("${jwt.refresh}") long refreshTokenValidity,
            Clock clock) {
        this.key = Keys.hmacShaKeyFor(key.getBytes(StandardCharsets.UTF_8));
        this.accessTokenValidity = accessTokenValidity;
        this.refreshTokenValidity = refreshTokenValidity;
        this.clock = clock;
    }

    public String getAccessToken(JwtPayload payload) {
        return buildToken(payload, TokenType.ACCESS, accessTokenValidity);
    }

    public String getRefreshToken(JwtPayload payload) {
        return buildToken(payload, TokenType.REFRESH, refreshTokenValidity);
    }

    private String buildToken(JwtPayload payload, TokenType type, long validityMillis) {
        Instant issuedAt = clock.instant();
        Date now = Date.from(issuedAt);
        io.jsonwebtoken.JwtBuilder builder = Jwts.builder()
                .subject(payload.userId())
                .claim(TYPE_CLAIM, type.name())
                .issuedAt(now)
                .expiration(Date.from(issuedAt.plusMillis(validityMillis)));
        if (type == TokenType.REFRESH) {
            // NumericDate(iat/exp)는 초 단위이므로 고정 시각에서도 회전 토큰을 구분할 고유 jti가 필요하다.
            builder.id(UUID.randomUUID().toString());
        }
        return builder.signWith(key).compact();
    }

    /**
     * 토큰의 서명·만료·용도(type)를 검증하고 userId를 반환한다.
     * access 만료 시 ACCESS_TOKEN_EXPIRED, refresh 만료 시 REFRESH_TOKEN_EXPIRED를 던진다.
     * 위·변조나 타입 불일치, subject가 숫자가 아니면 ACCESS_TOKEN_INVALID를 던진다.
     */
    public Long parseUserId(String token, TokenType expectedType) {
        try {
            Jws<Claims> parsedToken = parseClaims(token);
            Claims claims = parsedToken.getPayload();
            return toUserId(claims, expectedType);
        } catch (ExpiredJwtException e) {
            // 만료보다 용도·subject 계약을 먼저 검증해 wrong-type 토큰을 EXPIRED로 오분류하지 않는다.
            toUserId(e.getClaims(), expectedType);
            ErrorCode errorCode = expiredTokenErrorCode(expectedType);
            throw BusinessException.of(errorCode);
        } catch (JwtException | IllegalArgumentException e) {
            throw BusinessException.of(ErrorCode.ACCESS_TOKEN_INVALID);
        }
    }

    private Long toUserId(Claims claims, TokenType expectedType) {
        try {
            if (!expectedType.name().equals(claims.get(TYPE_CLAIM, String.class))) {
                throw BusinessException.of(ErrorCode.ACCESS_TOKEN_INVALID);
            }
            return Long.parseLong(claims.getSubject());
        } catch (JwtException | IllegalArgumentException e) {
            // ExpiredJwtException의 claims도 get(..., String.class) 시 RequiredTypeException을 던질 수 있다.
            // catch 블록 안에서 생긴 예외는 바깥의 후속 catch가 받지 못하므로 여기서 공통 계약으로 정규화한다.
            throw BusinessException.of(ErrorCode.ACCESS_TOKEN_INVALID);
        }
    }

    public Date getExpiration(String token) {
        Jws<Claims> parsedToken = parseClaims(token);
        Claims claims = parsedToken.getPayload();
        return claims.getExpiration();
    }

    private Jws<Claims> parseClaims(String token) {
        return Jwts.parser()
                .verifyWith(key)
                .clock(() -> Date.from(clock.instant()))
                .build()
                .parseSignedClaims(token);
    }

    private ErrorCode expiredTokenErrorCode(TokenType expectedType) {
        return expectedType == TokenType.REFRESH ? ErrorCode.REFRESH_TOKEN_EXPIRED : ErrorCode.ACCESS_TOKEN_EXPIRED;
    }
}
