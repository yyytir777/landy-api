package com.landy.core.global.config;

import java.time.Duration;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.web.client.RestClient;

@Configuration
public class RestClientConfig {

    public static final String SLACK_WEBHOOK = "SLACK_WEBHOOK";
    private static final Duration SLACK_WEBHOOK_CONNECTION_TIMEOUT = Duration.ofSeconds(3);
    private static final Duration SLACK_WEBHOOK_READ_TIMEOUT = Duration.ofSeconds(3);

    @Bean(name = SLACK_WEBHOOK)
    public RestClient slackWebhookRestClient() {
        SimpleClientHttpRequestFactory requestFactory = new SimpleClientHttpRequestFactory();
        requestFactory.setConnectTimeout(SLACK_WEBHOOK_CONNECTION_TIMEOUT);
        requestFactory.setReadTimeout(SLACK_WEBHOOK_READ_TIMEOUT);

        return RestClient.builder().requestFactory(requestFactory).build();
    }

    // 추후에 RestClient 추가가 필요할 경우(e.g. discordWebhookRestClient), Bean 이름과 Qualifier로 구분하기
}
