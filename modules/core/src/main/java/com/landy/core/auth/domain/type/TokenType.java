package com.landy.core.auth.domain.type;

/** JWT 용도 구분. access 토큰은 보호 API 접근용, refresh 토큰은 재발급 전용이다. */
public enum TokenType {
    ACCESS,
    REFRESH
}
