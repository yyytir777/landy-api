package com.landy.admin.global.auth;

import java.time.Instant;

/**
 * 대리 로그인으로 발급한 토큰 쌍과, refresh 토큰 저장에 쓸 그 토큰의 만료 시각이다.
 *
 * <p>만료 시각은 발급 시각에 유효 기간을 더한 값이 아니라 서명된 토큰의 {@code exp}(초 단위)를 다시 읽은 값이다. 사용자 API가
 * 저장하는 refresh 만료와 같아야 하기 때문이다.
 */
public record AdminIssuedTokens(String accessToken, String refreshToken, Instant refreshTokenExpiresAt) {}
