package com.landy.core.auth.infra.oauth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.when;

import java.util.List;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import com.landy.core.auth.application.dto.OAuthUserInfo;
import com.landy.usecases.global.exception.BusinessException;
import com.landy.usecases.global.exception.ErrorCode;

@ExtendWith(MockitoExtension.class)
class GoogleOauthClientTest {

    @Mock
    private GoogleApi googleApi;

    @Test
    @DisplayName("허용된 Google id token의 이메일을 정규화하고 전화번호 없이 반환한다")
    void fetch_returnsNormalizedEmailWithoutPhone() {
        GoogleOauthClient client = new GoogleOauthClient(googleApi, List.of("client-id"));
        when(googleApi.fetchEmail("id-token"))
                .thenReturn(new GoogleApi.GoogleTokenInfo("client-id", "User@Example.COM "));

        OAuthUserInfo info = client.fetchUserInfo("id-token");

        assertThat(info.email()).isEqualTo("user@example.com");
        assertThat(info.phone()).isNull();
    }

    @Test
    @DisplayName("Google 이메일이 없으면 OAuth 인증 실패로 거절한다")
    void fetch_missingEmail_throws() {
        GoogleOauthClient client = new GoogleOauthClient(googleApi, List.of("client-id"));
        when(googleApi.fetchEmail("id-token")).thenReturn(new GoogleApi.GoogleTokenInfo("client-id", null));

        assertThatThrownBy(() -> client.fetchUserInfo("id-token"))
                .isInstanceOf(BusinessException.class)
                .extracting(e -> ((BusinessException) e).getErrorCode())
                .isEqualTo(ErrorCode.OAUTH_AUTHENTICATION_FAILED);
    }
}
