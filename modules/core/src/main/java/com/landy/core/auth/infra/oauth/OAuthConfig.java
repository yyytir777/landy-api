package com.landy.core.auth.infra.oauth;

import java.time.Duration;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.client.ClientHttpRequestFactory;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.web.client.support.RestClientHttpServiceGroupConfigurer;
import org.springframework.web.service.registry.ImportHttpServices;

/**
 * KakaoApi, GoogleApi 인터페이스를 Spring Bean으로 등록해주는 설정 클래스.
 * 로그인 크리티컬 패스이므로 두 HTTP 클라이언트에 연결·읽기 타임아웃을 명시한다
 * (제공자 지연 시 요청 스레드 무한 대기 → 스레드풀 고갈 방지).
 * AppleApi는 회원 탈퇴 철회도 쓰므로 core의 AppleConfig가 같은 타임아웃으로 등록한다.
 */
@Configuration
@ImportHttpServices(group = OAuthConfig.KAKAO_GROUP, types = KakaoApi.class)
@ImportHttpServices(group = OAuthConfig.GOOGLE_GROUP, types = GoogleApi.class)
public class OAuthConfig {

    static final String KAKAO_GROUP = "kakao";
    static final String GOOGLE_GROUP = "google";

    private static final Duration CONNECT_TIMEOUT = Duration.ofSeconds(3);
    private static final Duration READ_TIMEOUT = Duration.ofSeconds(5);

    @Bean
    RestClientHttpServiceGroupConfigurer oauthClientTimeoutConfigurer() {
        return groups -> groups.filterByName(KAKAO_GROUP, GOOGLE_GROUP).forEachClient((group, builder) -> {
            ClientHttpRequestFactory requestFactory = timeoutRequestFactory();
            builder.requestFactory(requestFactory);
        });
    }

    private ClientHttpRequestFactory timeoutRequestFactory() {
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(CONNECT_TIMEOUT);
        factory.setReadTimeout(READ_TIMEOUT);
        return factory;
    }
}
