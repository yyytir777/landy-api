package com.landy.core.auth.infra.oauth;

import java.util.List;
import java.util.Locale;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;
import org.springframework.web.client.RestClientException;

import com.landy.core.auth.application.dto.OAuthUserInfo;
import com.landy.core.user.domain.type.OAuthProvider;
import com.landy.usecases.global.exception.BusinessException;
import com.landy.usecases.global.exception.ErrorCode;

@Component
public class GoogleOauthClient implements OAuthClient {

    private final GoogleApi googleApi;
    private final List<String> clientIds;

    public GoogleOauthClient(GoogleApi googleApi, @Value("${oauth.google.client-ids}") List<String> clientIds) {
        this.googleApi = googleApi;
        this.clientIds = clientIds;
    }

    @Override
    public boolean supports(OAuthProvider provider) {
        return provider == OAuthProvider.GOOGLE;
    }

    @Override
    public OAuthUserInfo fetchUserInfo(String token) {
        GoogleApi.GoogleTokenInfo info;
        try {
            info = googleApi.fetchEmail(token);
        } catch (RestClientException e) {
            throw BusinessException.of(ErrorCode.OAUTH_AUTHENTICATION_FAILED, "Google id token 검증에 실패했습니다");
        }
        if (info == null || !StringUtils.hasText(info.email())) {
            throw BusinessException.of(ErrorCode.OAUTH_AUTHENTICATION_FAILED, "Google id token 검증에 실패했습니다");
        }
        if (!clientIds.contains(info.aud())) {
            throw BusinessException.of(ErrorCode.OAUTH_AUTHENTICATION_FAILED, "허용되지 않은 client id입니다");
        }
        String normalizedEmail = info.email().trim().toLowerCase(Locale.ROOT);
        return OAuthUserInfo.of(normalizedEmail, null);
    }
}
