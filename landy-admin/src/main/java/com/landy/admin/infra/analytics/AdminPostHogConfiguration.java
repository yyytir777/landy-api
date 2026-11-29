package com.landy.admin.infra.analytics;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.util.Assert;

import com.posthog.server.PostHog;
import com.posthog.server.PostHogConfig;
import com.posthog.server.PostHogInterface;

/**
 * 관리자가 사용자 대신 수행한 임차인 등록·삭제의 분석 이벤트를 보내는 관리자 소유 PostHog 클라이언트다.
 *
 * <p>사용자 API와 같은 {@code posthog.*} 키를 읽고, 분석을 명시적으로 켠 환경에서만 SDK와 전송 큐를 만든다. 통합 실행에서는 사용자
 * 경로의 클라이언트와 한 컨텍스트에 있으므로 기본 후보에서 빼고 관리자 리스너만 이름으로 주입받는다.
 */
@Configuration(proxyBeanMethods = false)
@ConditionalOnProperty(name = "posthog.enabled", havingValue = "true")
public class AdminPostHogConfiguration {

    public static final String ADMIN_POST_HOG = "adminPostHog";

    @Bean(name = ADMIN_POST_HOG, destroyMethod = "close", defaultCandidate = false)
    PostHogInterface adminPostHog(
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
