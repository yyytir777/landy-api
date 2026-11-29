package com.landy.core.auth.infra.apple;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.Base64;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;
import org.springframework.util.MultiValueMap;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.ResourceAccessException;

import com.landy.usecases.global.exception.BusinessException;
import com.landy.usecases.global.exception.ErrorCode;

@ExtendWith(MockitoExtension.class)
class AppleTokenClientTest {

    @Mock
    private AppleApi appleApi;

    @Mock
    private AppleClientSecretGenerator clientSecretGenerator;

    private AppleTokenClient tokenClient;

    @BeforeEach
    void setUp() {
        AppleProperties properties = new AppleProperties(
                "com.landy.app",
                "TEAM",
                "KEY",
                "private-key",
                Base64.getEncoder().encodeToString(new byte[32]));
        tokenClient = new AppleTokenClient(appleApi, clientSecretGenerator, properties);
        when(clientSecretGenerator.generate()).thenReturn("client-secret");
    }

    @Test
    @DisplayName("authorization code를 Apple refresh token으로 교환한다")
    void exchangeSendsRequiredForm() {
        when(appleApi.exchange(any())).thenReturn(new AppleApi.TokenResponse("refresh-token"));

        String refreshToken = tokenClient.exchange("authorization-code");

        assertThat(refreshToken).isEqualTo("refresh-token");
        ArgumentCaptor<MultiValueMap<String, String>> form = ArgumentCaptor.forClass(MultiValueMap.class);
        verify(appleApi).exchange(form.capture());
        assertThat(form.getValue().toSingleValueMap())
                .containsEntry("client_id", "com.landy.app")
                .containsEntry("client_secret", "client-secret")
                .containsEntry("code", "authorization-code")
                .containsEntry("grant_type", "authorization_code");
    }

    @Test
    @DisplayName("Apple refresh token을 token type hint와 함께 철회한다")
    void revokeSendsRequiredForm() {
        tokenClient.revoke("refresh-token");

        ArgumentCaptor<MultiValueMap<String, String>> form = ArgumentCaptor.forClass(MultiValueMap.class);
        verify(appleApi).revoke(form.capture());
        assertThat(form.getValue().toSingleValueMap())
                .containsEntry("client_id", "com.landy.app")
                .containsEntry("client_secret", "client-secret")
                .containsEntry("token", "refresh-token")
                .containsEntry("token_type_hint", "refresh_token");
    }

    @Test
    @DisplayName("잘못된 authorization code는 OAuth 인증 실패로 변환한다")
    void exchangeMapsBadRequestToAuthenticationFailure() {
        when(appleApi.exchange(any())).thenThrow(new HttpClientErrorException(HttpStatus.BAD_REQUEST));

        assertError(() -> tokenClient.exchange("expired-code"), ErrorCode.OAUTH_AUTHENTICATION_FAILED);
    }

    @Test
    @DisplayName("Apple token endpoint 연결 장애는 provider unavailable로 변환한다")
    void exchangeMapsTransportFailureToUnavailable() {
        when(appleApi.exchange(any())).thenThrow(new ResourceAccessException("timeout"));

        assertError(() -> tokenClient.exchange("authorization-code"), ErrorCode.OAUTH_PROVIDER_UNAVAILABLE);
    }

    @Test
    @DisplayName("Apple token 철회 실패는 전용 탈퇴 오류로 변환한다")
    void revokeMapsFailureToRevocationFailed() {
        org.mockito.Mockito.doThrow(new ResourceAccessException("timeout"))
                .when(appleApi)
                .revoke(any());

        assertError(() -> tokenClient.revoke("refresh-token"), ErrorCode.APPLE_TOKEN_REVOCATION_FAILED);
    }

    private void assertError(Runnable action, ErrorCode errorCode) {
        assertThatThrownBy(action::run)
                .isInstanceOf(BusinessException.class)
                .extracting(e -> ((BusinessException) e).getErrorCode())
                .isEqualTo(errorCode);
    }
}
