package com.landy.core.subscription.infra.revenuecat;

import java.io.IOException;
import java.net.HttpURLConnection;
import java.time.Clock;

import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.web.client.RestClient;

import tools.jackson.databind.ObjectMapper;

@Configuration
@EnableConfigurationProperties(RevenueCatProperties.class)
public class RevenueCatConfig {

    public static final String REVENUECAT_REST_CLIENT = "revenueCatRestClient";

    @Bean(name = REVENUECAT_REST_CLIENT, defaultCandidate = false)
    RestClient revenueCatRestClient(RevenueCatProperties properties) {
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory() {
            @Override
            protected void prepareConnection(HttpURLConnection connection, String method) throws IOException {
                super.prepareConnection(connection, method);
                // 페이지 URL을 확인했어도 redirect를 따라가면 원천/secret 수신 경계가 달라진다.
                connection.setInstanceFollowRedirects(false);
            }
        };
        factory.setConnectTimeout(properties.connectTimeout());
        factory.setReadTimeout(properties.readTimeout());
        return RestClient.builder()
                .baseUrl("https://api.revenuecat.com")
                .requestFactory(factory)
                .build();
    }

    @Bean
    RevenueCatClient revenueCatClient(
            RevenueCatProperties properties,
            @Qualifier(REVENUECAT_REST_CLIENT) RestClient client,
            Clock clock,
            ObjectMapper objectMapper) {
        return new RevenueCatClient(properties, client, clock, objectMapper);
    }
}
