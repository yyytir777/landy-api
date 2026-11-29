package com.landy.admin.global.auth;

import java.nio.charset.StandardCharsets;

import javax.crypto.SecretKey;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import io.jsonwebtoken.security.Keys;
import lombok.Getter;

/**
 * 관리자 토큰 검증과 대리 로그인 토큰 발급 설정이다.
 *
 * <p>관리자는 사용자 API가 발급한 토큰으로 인증하고, 대리 로그인으로 사용자 API가 받아들일 토큰을 발급한다. 그래서 키를 따로
 * 두지 않고 사용자 API와 같은 {@code jwt.*} 키를 같은 방식으로 읽는다. 세 키가 모두 있어야 기동하고, 서명 키는 설정 문자열의
 * UTF-8 바이트로 만들며 HMAC-SHA 최소 길이(256비트)보다 짧으면 기동이 실패한다.
 */
@Getter
@Component
public class AdminJwtProperties {

    private final SecretKey signingKey;
    private final long accessTokenValidity;
    private final long refreshTokenValidity;

    public AdminJwtProperties(
            @Value("${jwt.key}") String key,
            @Value("${jwt.access}") long accessTokenValidity,
            @Value("${jwt.refresh}") long refreshTokenValidity) {
        // 키 길이에 따라 HS256/384/512가 정해지므로 사용자 API와 같은 파생 방식을 그대로 쓴다.
        this.signingKey = Keys.hmacShaKeyFor(key.getBytes(StandardCharsets.UTF_8));
        this.accessTokenValidity = accessTokenValidity;
        this.refreshTokenValidity = refreshTokenValidity;
    }
}
