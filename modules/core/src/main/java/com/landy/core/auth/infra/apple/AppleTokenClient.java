package com.landy.core.auth.infra.apple;

import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;
import org.springframework.util.StringUtils;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClientException;

import lombok.extern.slf4j.Slf4j;

import com.landy.usecases.global.exception.BusinessException;
import com.landy.usecases.global.exception.ErrorCode;

@Slf4j
public class AppleTokenClient {

    private final AppleApi appleApi;
    private final AppleClientSecretGenerator clientSecretGenerator;
    private final AppleProperties properties;

    public AppleTokenClient(
            AppleApi appleApi, AppleClientSecretGenerator clientSecretGenerator, AppleProperties properties) {
        this.appleApi = appleApi;
        this.clientSecretGenerator = clientSecretGenerator;
        this.properties = properties;
    }

    public String exchange(String authorizationCode) {
        try {
            MultiValueMap<String, String> exchangeRequest = exchangeForm(authorizationCode);
            AppleApi.TokenResponse response = appleApi.exchange(exchangeRequest);
            if (response == null || !StringUtils.hasText(response.refreshToken())) {
                throw BusinessException.of(ErrorCode.OAUTH_AUTHENTICATION_FAILED);
            }
            return response.refreshToken();
        } catch (HttpClientErrorException e) {
            log.warn("Apple token 교환 실패(4xx)", e);
            throw BusinessException.of(ErrorCode.OAUTH_AUTHENTICATION_FAILED);
        } catch (RestClientException e) {
            log.warn("Apple token 교환 실패(전송 계층)", e);
            throw BusinessException.of(ErrorCode.OAUTH_PROVIDER_UNAVAILABLE);
        }
    }

    public void revoke(String refreshToken) {
        try {
            MultiValueMap<String, String> revokeRequest = revokeForm(refreshToken);
            appleApi.revoke(revokeRequest);
        } catch (RestClientException e) {
            log.warn("Apple token 철회 실패", e);
            throw BusinessException.of(ErrorCode.APPLE_TOKEN_REVOCATION_FAILED);
        }
    }

    private MultiValueMap<String, String> exchangeForm(String authorizationCode) {
        LinkedMultiValueMap<String, String> form = commonForm();
        form.add("code", authorizationCode);
        form.add("grant_type", "authorization_code");
        return form;
    }

    private MultiValueMap<String, String> revokeForm(String refreshToken) {
        LinkedMultiValueMap<String, String> form = commonForm();
        form.add("token", refreshToken);
        form.add("token_type_hint", "refresh_token");
        return form;
    }

    private LinkedMultiValueMap<String, String> commonForm() {
        LinkedMultiValueMap<String, String> form = new LinkedMultiValueMap<>();
        form.add("client_id", properties.clientId());
        String clientSecret = clientSecretGenerator.generate();
        form.add("client_secret", clientSecret);
        return form;
    }
}
