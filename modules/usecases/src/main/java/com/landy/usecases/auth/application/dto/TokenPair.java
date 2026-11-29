package com.landy.usecases.auth.application.dto;

public record TokenPair(String accessToken, String refreshToken) {

    public static TokenPair of(String accessToken, String refreshToken) {
        return new TokenPair(accessToken, refreshToken);
    }
}
