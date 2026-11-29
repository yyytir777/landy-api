package com.landy.core.auth.infra.oauth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import com.landy.core.auth.application.dto.OAuthUserInfo;
import com.landy.usecases.global.exception.BusinessException;
import com.landy.usecases.global.exception.ErrorCode;

@ExtendWith(MockitoExtension.class)
class KakaoOauthClientTest {

    private static final String ACCOUNT_PROPERTY_KEYS = "[\"kakao_account.email\",\"kakao_account.phone_number\"]";

    @Mock
    private KakaoApi kakaoApi;

    @ParameterizedTest(name = "{0} -> {1}")
    @DisplayName("Kakao 이메일·전화번호를 저장 형식으로 정규화하고, 010 번호가 아니면 SMS 인증 폴백을 위해 phone을 null로 반환한다")
    @CsvSource(
            nullValues = "null",
            value = {
                "'+82 10-1234-5678', 010-1234-5678",
                "'+82 010-1234-5678', 010-1234-5678",
                "null, null",
                "'+1 202-555-0100', null"
            })
    void fetch_normalizesEmailAndPhone(String rawPhone, String expectedPhone) {
        KakaoOauthClient client = new KakaoOauthClient(kakaoApi);
        KakaoApi.KakaoAccount account = new KakaoApi.KakaoAccount("User@Example.COM ", rawPhone);
        when(kakaoApi.fetchEmail("Bearer access-token", ACCOUNT_PROPERTY_KEYS))
                .thenReturn(new KakaoApi.KakaoUserResponse(account));

        OAuthUserInfo info = client.fetchUserInfo("access-token");

        assertThat(info.email()).isEqualTo("user@example.com");
        assertThat(info.phone()).isEqualTo(expectedPhone);
        verify(kakaoApi).fetchEmail("Bearer access-token", ACCOUNT_PROPERTY_KEYS);
    }

    @Test
    @DisplayName("Kakao 이메일이 없으면 OAuth 인증 실패로 거절한다")
    void fetch_missingEmail_throws() {
        KakaoOauthClient client = new KakaoOauthClient(kakaoApi);
        KakaoApi.KakaoAccount account = new KakaoApi.KakaoAccount(null, "+82 10-1234-5678");
        when(kakaoApi.fetchEmail("Bearer access-token", ACCOUNT_PROPERTY_KEYS))
                .thenReturn(new KakaoApi.KakaoUserResponse(account));

        assertThatThrownBy(() -> client.fetchUserInfo("access-token"))
                .isInstanceOf(BusinessException.class)
                .extracting(e -> ((BusinessException) e).getErrorCode())
                .isEqualTo(ErrorCode.OAUTH_AUTHENTICATION_FAILED);
    }
}
