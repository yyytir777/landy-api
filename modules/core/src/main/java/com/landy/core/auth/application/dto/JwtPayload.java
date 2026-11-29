package com.landy.core.auth.application.dto;

public record JwtPayload(String userId) {

    public static JwtPayload of(Long userId) {
        return new JwtPayload(userId.toString());
    }
}
