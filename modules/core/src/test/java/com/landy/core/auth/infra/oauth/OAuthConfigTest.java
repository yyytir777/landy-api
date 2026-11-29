package com.landy.core.auth.infra.oauth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.security.KeyPairGenerator;
import java.time.Clock;
import java.time.ZoneOffset;
import java.util.Base64;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.support.RestClientHttpServiceGroupConfigurer;
import org.springframework.web.service.registry.HttpServiceGroupConfigurer.Groups;

import com.landy.core.auth.infra.apple.AppleApi;
import com.landy.core.auth.infra.apple.AppleConfig;

class OAuthConfigTest {

    @Test
    @DisplayName("로그인 설정과 core Apple 설정을 함께 조립해도 공급자별 HTTP 클라이언트는 하나씩이다")
    void loginAndSharedAppleConfigurationRegisterEachProviderOnce() throws Exception {
        new ApplicationContextRunner()
                .withUserConfiguration(OAuthConfig.class, AppleConfig.class)
                .withBean(Clock.class, () -> Clock.system(ZoneOffset.UTC))
                .withPropertyValues(appleProperties())
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context).hasSingleBean(KakaoApi.class);
                    assertThat(context).hasSingleBean(GoogleApi.class);
                    assertThat(context).hasSingleBean(AppleApi.class);
                });
    }

    @Test
    @DisplayName("로그인 타임아웃 설정은 Apple 그룹을 core 설정에 맡기고 카카오·구글에만 적용한다")
    @SuppressWarnings("unchecked")
    void timeoutConfigurerTargetsLoginOnlyGroups() {
        Groups<RestClient.Builder> groups = mock(Groups.class);
        when(groups.filterByName(any(String[].class))).thenReturn(groups);
        RestClientHttpServiceGroupConfigurer configurer = new OAuthConfig().oauthClientTimeoutConfigurer();

        configurer.configureGroups(groups);

        verify(groups).filterByName("kakao", "google");
    }

    private static String[] appleProperties() throws Exception {
        KeyPairGenerator keyPairGenerator = KeyPairGenerator.getInstance("EC");
        keyPairGenerator.initialize(256);
        String privateKey = Base64.getEncoder()
                .encodeToString(keyPairGenerator.generateKeyPair().getPrivate().getEncoded());
        return new String[] {
            "oauth.apple.client-id=com.landy.test",
            "oauth.apple.team-id=TESTTEAM",
            "oauth.apple.key-id=TESTKEY",
            "oauth.apple.private-key-base64=" + privateKey,
            "oauth.apple.token-encryption-key=" + Base64.getEncoder().encodeToString(new byte[32])
        };
    }
}
