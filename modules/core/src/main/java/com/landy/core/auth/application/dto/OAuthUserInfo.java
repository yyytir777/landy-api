package com.landy.core.auth.application.dto;

/** OAuth provider가 검증한 사용자 정보. 신뢰 가능한 전화번호를 제공하지 않으면 phone은 null이다. */
public record OAuthUserInfo(String email, String phone, String subject) {

    public static OAuthUserInfo of(String email, String phone) {
        return new OAuthUserInfo(email, phone);
    }

    public static OAuthUserInfo of(String email, String phone, String subject) {
        return new OAuthUserInfo(email, phone, subject);
    }

    public OAuthUserInfo(String email, String phone) {
        this(email, phone, null);
    }
}
