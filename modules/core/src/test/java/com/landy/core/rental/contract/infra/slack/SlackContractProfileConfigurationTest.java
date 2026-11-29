package com.landy.core.rental.contract.infra.slack;

import static com.landy.core.global.config.RestClientConfig.SLACK_WEBHOOK;
import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.web.client.RestClient;

class SlackContractProfileConfigurationTest {

    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = {"local", "dev"})
    @DisplayName("local/dev 프로파일은 기본적으로 Slack 알림 없이 기동한다")
    void slackIsDisabledByDefaultInLocalAndDev(String profile) {
        try (ConfigurableApplicationContext context = start(profile)) {
            assertThat(context.getEnvironment().getProperty("slack.contract.enabled", Boolean.class))
                    .isFalse();
            assertThat(context.getBean(SlackContractReviewNotifier.class)).isNotNull();
        }
    }

    private ConfigurableApplicationContext start(String profile) {
        return new SpringApplicationBuilder(TestConfiguration.class)
                .profiles(profile)
                .web(WebApplicationType.NONE)
                .run();
    }

    @Configuration(proxyBeanMethods = false)
    @Import(SlackContractReviewNotifier.class)
    static class TestConfiguration {

        @Bean(name = SLACK_WEBHOOK)
        RestClient slackWebhookRestClient() {
            return RestClient.create();
        }
    }
}
