package com.landy.core.auth.infra.apple;

import java.time.Clock;
import java.time.Duration;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.web.client.support.RestClientHttpServiceGroupConfigurer;
import org.springframework.web.service.registry.ImportHttpServices;

/**
 * 로그인과 회원 탈퇴가 공유하는 Apple 토큰 교환·철회 및 자격 증명 보관을 구성한다.
 * 탈퇴 철회가 apis의 로그인 설정에 기대지 않도록 Apple HTTP 클라이언트와 타임아웃도 여기서 등록한다.
 */
@Configuration
@ImportHttpServices(group = AppleConfig.HTTP_SERVICE_GROUP, types = AppleApi.class)
public class AppleConfig {

    static final String HTTP_SERVICE_GROUP = "apple";

    // 로그인 공급자 클라이언트와 같은 값이다. 제공자 지연이 요청 스레드를 무한히 붙잡지 않게 한다.
    private static final Duration CONNECT_TIMEOUT = Duration.ofSeconds(3);
    private static final Duration READ_TIMEOUT = Duration.ofSeconds(5);

    @Bean
    RestClientHttpServiceGroupConfigurer appleClientTimeoutConfigurer() {
        return groups -> groups.filterByName(HTTP_SERVICE_GROUP).forEachClient((group, builder) -> {
            SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
            factory.setConnectTimeout(CONNECT_TIMEOUT);
            factory.setReadTimeout(READ_TIMEOUT);
            builder.requestFactory(factory);
        });
    }

    @Bean
    AppleProperties appleProperties(
            @Value("${oauth.apple.client-id}") String clientId,
            @Value("${oauth.apple.team-id}") String teamId,
            @Value("${oauth.apple.key-id}") String keyId,
            @Value("${oauth.apple.private-key-base64}") String privateKeyBase64,
            @Value("${oauth.apple.token-encryption-key}") String tokenEncryptionKey) {
        return new AppleProperties(clientId, teamId, keyId, privateKeyBase64, tokenEncryptionKey);
    }

    @Bean
    AppleTokenCipher appleTokenCipher(AppleProperties properties) {
        return new AppleTokenCipher(properties.tokenEncryptionKey());
    }

    @Bean
    AppleClientSecretGenerator appleClientSecretGenerator(AppleProperties properties, Clock clock) {
        return new AppleClientSecretGenerator(properties, clock);
    }

    @Bean
    AppleTokenClient appleTokenClient(
            AppleApi appleApi, AppleClientSecretGenerator generator, AppleProperties properties) {
        return new AppleTokenClient(appleApi, generator, properties);
    }
}
