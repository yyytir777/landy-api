package com.landy.core.auth.infra.apple;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.ZoneOffset;
import java.util.Arrays;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.springframework.boot.test.context.ConfigDataApplicationContextInitializer;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.http.client.ClientHttpRequestFactory;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.support.RestClientHttpServiceGroupConfigurer;
import org.springframework.web.service.registry.HttpServiceGroup;
import org.springframework.web.service.registry.HttpServiceGroupConfigurer.ClientCallback;
import org.springframework.web.service.registry.HttpServiceGroupConfigurer.Groups;

import com.landy.core.auth.infra.oauth.AppleOauthClient;

/** Apple 인증 인프라의 빈 구성, HTTP 클라이언트 타임아웃과 잘못된 설정의 기동 실패를 검증한다. */
class AppleConfigTest {

    private static final String PRIVATE_KEY =
            "MIGHAgEAMBMGByqGSM49AgEGCCqGSM49AwEHBG0wawIBAQQgJI4XUZPWbCaRjtVkIsfSnxizxUhciTuwmE6S3NVIWM6hRANCAAT39u6wNYdT1kmhpZNXCWRTcTM36FKL3fSrLX7+pi5KBT2FjjncUdbsrzOUyQngSUF2SIJw0nKSCKn3mVyzSnI2";

    private final ApplicationContextRunner contextRunner = new ApplicationContextRunner()
            .withUserConfiguration(AppleConfig.class)
            .withBean(Clock.class, () -> Clock.system(ZoneOffset.UTC));

    @ParameterizedTest
    @ValueSource(strings = {"", "prod"})
    @DisplayName("공통 runtime YAML은 환경값으로 Apple 토큰 인프라를 조립하고 로그인 빈을 요구하지 않는다")
    void runtimeEnvironmentCreatesAppleBeans(String profile) {
        runtimeContext(contextRunner, profile)
                .withPropertyValues(validEnvironment())
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context).hasSingleBean(AppleApi.class);
                    assertThat(context).hasSingleBean(AppleProperties.class);
                    assertThat(context).hasSingleBean(AppleTokenClient.class);
                    assertThat(context).hasSingleBean(AppleTokenCipher.class);
                    assertThat(context).doesNotHaveBean(AppleOauthClient.class);
                    assertThat(context).doesNotHaveBean(AppleJwkCache.class);
                    assertThat(context.getBean(AppleProperties.class))
                            .isEqualTo(new AppleProperties(
                                    "com.landy.test",
                                    "TESTTEAM",
                                    "TESTKEY",
                                    PRIVATE_KEY,
                                    "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA="));
                });
    }

    @Test
    @DisplayName("로그인 설정을 함께 조립하면 기존 Apple 로그인 빈을 한 번씩 생성한다")
    void loginConfigurationCompletesAppleBeans() {
        contextRunner
                .withUserConfiguration(AppleLoginConfig.class)
                .withPropertyValues(validProperties())
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context).hasSingleBean(AppleOauthClient.class);
                    assertThat(context).hasSingleBean(AppleJwkCache.class);
                    assertThat(context).hasSingleBean(AppleTokenClient.class);
                    assertThat(context).hasSingleBean(AppleTokenCipher.class);
                });
    }

    @Test
    @DisplayName("Apple 그룹에만 기존 로그인 클라이언트와 같은 연결·읽기 타임아웃을 적용한다")
    @SuppressWarnings("unchecked")
    void timeoutConfigurerTargetsOnlyAppleGroup() {
        Groups<RestClient.Builder> groups = mock(Groups.class);
        when(groups.filterByName(any(String[].class))).thenReturn(groups);
        RestClientHttpServiceGroupConfigurer configurer = new AppleConfig().appleClientTimeoutConfigurer();

        configurer.configureGroups(groups);

        verify(groups).filterByName("apple");
        ArgumentCaptor<ClientCallback<RestClient.Builder>> callback = ArgumentCaptor.forClass(ClientCallback.class);
        verify(groups).forEachClient(callback.capture());
        RestClient.Builder builder = mock(RestClient.Builder.class);
        callback.getValue().withClient(mock(HttpServiceGroup.class), builder);
        ArgumentCaptor<ClientHttpRequestFactory> requestFactory =
                ArgumentCaptor.forClass(ClientHttpRequestFactory.class);
        verify(builder).requestFactory(requestFactory.capture());
        assertThat(requestFactory.getValue()).isInstanceOf(SimpleClientHttpRequestFactory.class);
        assertThat(ReflectionTestUtils.getField(requestFactory.getValue(), "connectTimeout"))
                .isEqualTo(3_000);
        assertThat(ReflectionTestUtils.getField(requestFactory.getValue(), "readTimeout"))
                .isEqualTo(5_000);
    }

    @Test
    @DisplayName("Apple token 암호화 키가 32바이트가 아니면 startup에 실패한다")
    void invalidEncryptionKeyFailsStartup() {
        contextRunner
                .withPropertyValues(
                        "oauth.apple.client-id=com.landy.test",
                        "oauth.apple.team-id=TESTTEAM",
                        "oauth.apple.key-id=TESTKEY",
                        "oauth.apple.private-key-base64=" + PRIVATE_KEY,
                        "oauth.apple.token-encryption-key=AA==")
                .run(context -> assertThat(context).hasFailed());
    }

    @Test
    @DisplayName("Apple client/team/key ID가 비어 있으면 startup에 실패한다")
    void blankIdentifiersFailStartup() {
        for (String property : new String[] {"oauth.apple.client-id=", "oauth.apple.team-id=", "oauth.apple.key-id="}) {
            contextRunner
                    .withPropertyValues(validProperties())
                    .withPropertyValues(property)
                    .run(context -> assertThat(context).hasFailed());
        }
    }

    @ParameterizedTest
    @CsvSource({
        "APPLE_CLIENT_ID,oauth.apple.client-id",
        "APPLE_TEAM_ID,oauth.apple.team-id",
        "APPLE_KEY_ID,oauth.apple.key-id",
        "APPLE_PRIVATE_KEY_BASE64,oauth.apple.private-key-base64",
        "APPLE_TOKEN_ENCRYPTION_KEY,oauth.apple.token-encryption-key"
    })
    void requiredAppleSettingHasNoFallbackForMissingEnvironment(String missingEnvironment, String property) {
        String[] environment = Arrays.stream(validEnvironment())
                .filter(entry -> !entry.startsWith(missingEnvironment + "="))
                .toArray(String[]::new);
        runtimeContext(new ApplicationContextRunner(), "prod")
                .withPropertyValues(environment)
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    // Binder는 미해결 문자열을 허용할 수 있으므로 기동 실패와 설정의 기본값 없음은 별개 계약이다.
                    var effectiveEnvironment = context.getEnvironment();
                    assertThatThrownBy(() -> effectiveEnvironment.getRequiredProperty(property))
                            .isInstanceOf(IllegalArgumentException.class)
                            .hasMessageContaining(missingEnvironment);
                });
    }

    /** 실제 Config Data가 profile 조건을 적용하되 개발 머신 환경과 test fixture 설정은 입력으로 섞지 않는다. */
    private ApplicationContextRunner runtimeContext(ApplicationContextRunner runner, String profile) {
        return runner.withInitializer(context -> {
                    context.getEnvironment()
                            .getPropertySources()
                            .remove(StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME);
                    context.getEnvironment()
                            .getPropertySources()
                            .remove(StandardEnvironment.SYSTEM_PROPERTIES_PROPERTY_SOURCE_NAME);
                })
                .withInitializer(new ConfigDataApplicationContextInitializer())
                .withPropertyValues(
                        "spring.profiles.active=" + profile,
                        "spring.config.location=classpath:landy-runtime.yml"
                                + (profile.isEmpty() ? "" : ",classpath:application-" + profile + ".yml"));
    }

    private String[] validEnvironment() {
        return new String[] {
            "APPLE_CLIENT_ID=com.landy.test",
            "APPLE_TEAM_ID=TESTTEAM",
            "APPLE_KEY_ID=TESTKEY",
            "APPLE_PRIVATE_KEY_BASE64=" + PRIVATE_KEY,
            "APPLE_TOKEN_ENCRYPTION_KEY=AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA="
        };
    }

    private String[] validProperties() {
        return new String[] {
            "oauth.apple.client-id=com.landy.test",
            "oauth.apple.team-id=TESTTEAM",
            "oauth.apple.key-id=TESTKEY",
            "oauth.apple.private-key-base64=" + PRIVATE_KEY,
            "oauth.apple.token-encryption-key=AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA="
        };
    }
}
