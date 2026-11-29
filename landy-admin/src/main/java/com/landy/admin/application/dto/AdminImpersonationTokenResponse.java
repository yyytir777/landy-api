package com.landy.admin.application.dto;

import com.landy.admin.global.auth.AdminIssuedTokens;

public record AdminImpersonationTokenResponse(String accessToken, String refreshToken) {

    public static AdminImpersonationTokenResponse from(AdminIssuedTokens issuedTokens) {
        return new AdminImpersonationTokenResponse(issuedTokens.accessToken(), issuedTokens.refreshToken());
    }
}
