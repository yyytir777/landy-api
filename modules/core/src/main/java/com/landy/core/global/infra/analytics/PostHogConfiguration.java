package com.landy.core.global.infra.analytics;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.util.Assert;

import com.posthog.server.PostHog;
import com.posthog.server.PostHogConfig;
import com.posthog.server.PostHogInterface;

/** 제품 분석을 명시적으로 활성화한 환경에서만 서버 SDK와 전송 큐를 생성한다. */
@Configuration(proxyBeanMethods = false)
@ConditionalOnProperty(name = "posthog.enabled", havingValue = "true")
public class PostHogConfiguration {

    @Bean(destroyMethod = "close")
    PostHogInterface postHog(
            @Value("${posthog.api-key:}") String apiKey,
            @Value("${posthog.host:https://us.i.posthog.com}") String host) {
        Assert.hasText(apiKey, "posthog.enabled=true이면 posthog.api-key가 필요합니다.");
        Assert.hasText(host, "posthog.enabled=true이면 posthog.host가 필요합니다.");

        PostHogConfig config = PostHogConfig.builder(apiKey)
                .host(host)
                .preloadFeatureFlags(false)
                .build();
        return PostHog.with(config);
    }
}
