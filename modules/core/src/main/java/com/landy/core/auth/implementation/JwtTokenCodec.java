package com.landy.core.auth.implementation;

import java.util.Date;

import org.springframework.stereotype.Component;

import lombok.RequiredArgsConstructor;

import com.landy.core.auth.application.dto.JwtPayload;
import com.landy.core.auth.domain.type.TokenType;
import com.landy.core.auth.infra.jwt.JwtUtils;
import com.landy.usecases.auth.application.dto.TokenPair;

/** JWT 서명·파싱과 발급 형식을 업무 흐름에서 숨긴다. */
@Component
@RequiredArgsConstructor
public class JwtTokenCodec {

    private final JwtUtils jwtUtils;

    /**
     * 토큰의 서명·만료와 요구한 종류를 검증한 뒤 인증에 사용할 사용자 ID를 반환한다.
     */
    public Long parseUserId(String token, TokenType type) {
        return jwtUtils.parseUserId(token, type);
    }

    /**
     * 휴대폰 인증 등 제한된 가입 흐름에 필요한 access token만 발급한다.
     */
    public String issueAccessToken(Long userId) {
        JwtPayload payload = JwtPayload.of(userId);
        return jwtUtils.getAccessToken(payload);
    }

    /**
     * 같은 사용자 식별자로 access token과 refresh token을 발급한다. 저장소 등록은 호출 작업이 담당한다.
     */
    public TokenPair issue(Long userId) {
        JwtPayload payload = JwtPayload.of(userId);
        String accessToken = jwtUtils.getAccessToken(payload);
        String refreshToken = jwtUtils.getRefreshToken(payload);
        return TokenPair.of(accessToken, refreshToken);
    }

    /**
     * 발급한 JWT의 만료 시각을 읽어 refresh token 저장소의 만료 기준으로 사용한다.
     */
    public Date expiresAt(String token) {
        return jwtUtils.getExpiration(token);
    }
}
