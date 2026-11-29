package com.landy.usecases.auth.application.dto;

import com.landy.usecases.user.application.type.ExternalUserStatus;

public record LoginResponse(
        AuthResult result, Long userId, String accessToken, String refreshToken, ExternalUserStatus userStatus) {

    public static LoginResponse of(
            AuthResult result, Long userId, String accessToken, String refreshToken, ExternalUserStatus userStatus) {
        return new LoginResponse(result, userId, accessToken, refreshToken, userStatus);
    }
}
