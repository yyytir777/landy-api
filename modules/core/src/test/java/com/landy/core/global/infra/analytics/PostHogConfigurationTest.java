package com.landy.core.global.infra.analytics;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.io.InputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.Optional;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.zip.GZIPInputStream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import com.posthog.server.PostHogInterface;
import com.sun.net.httpserver.HttpServer;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import com.landy.core.auth.domain.event.UserLoggedInEvent;
import com.landy.core.rental.tenant.domain.event.ContractAddedEvent;
import com.landy.core.rental.tenant.domain.type.BillingCycle;
import com.landy.core.rental.tenant.implementation.TenantCountReader;
import com.landy.core.rental.tenant.infra.analytics.ContractAddedPostHogListener;
import com.landy.core.rental.tenant.infra.analytics.TenantCountPostHogListener;

class PostHogConfigurationTest {

    private final ApplicationContextRunner contextRunner = new ApplicationContextRunner()
            .withBean(TenantCountReader.class, () -> mock(TenantCountReader.class))
            .withUserConfiguration(
                    PostHogConfiguration.class, ContractAddedPostHogListener.class, TenantCountPostHogListener.class);

    // ""는 기본값(속성 없음), 두 번째는 키가 있어도 enabled=false면 꺼져야 함
    @ParameterizedTest
    @ValueSource(strings = {"", "posthog.enabled=false,posthog.api-key=phc_test_only"})
    void disabledUnlessExplicitlyEnabledEvenWithProjectKey(String properties) {
        ApplicationContextRunner runner =
                properties.isEmpty() ? contextRunner : contextRunner.withPropertyValues(properties.split(","));
        runner.run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context).doesNotHaveBean(PostHogInterface.class);
            assertThat(context).doesNotHaveBean(ContractAddedPostHogListener.class);
            assertThat(context).doesNotHaveBean(TenantCountPostHogListener.class);
        });
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "posthog.api-key=", "posthog.api-key=   "})
    void enabledWithoutNonblankKeyFailsWithClearConfigurationError(String property) {
        ApplicationContextRunner enabled = contextRunner.withPropertyValues("posthog.enabled=true");
        if (!property.isEmpty()) {
            enabled = enabled.withPropertyValues(property);
        }

        enabled.run(context -> {
            assertThat(context).hasFailed();
            assertThat(context.getStartupFailure())
                    .hasRootCauseInstanceOf(IllegalArgumentException.class)
                    .hasRootCauseMessage("posthog.enabled=true이면 posthog.api-key가 필요합니다.");
        });
    }

    @Test
    void enabledWithoutHostFailsWithClearConfigurationError() {
        contextRunner
                .withPropertyValues("posthog.enabled=true", "posthog.api-key=phc_test_only", "posthog.host=")
                .run(context -> {
                    assertThat(context).hasFailed();
                    assertThat(context.getStartupFailure())
                            .hasRootCauseInstanceOf(IllegalArgumentException.class)
                            .hasRootCauseMessage("posthog.enabled=true이면 posthog.host가 필요합니다.");
                });
    }

    @Test
    void configuredSdkSendsContractAddedAndNumericPersonCountToConfiguredHost() throws Exception {
        BlockingQueue<CapturedRequest> requests = new LinkedBlockingQueue<>();
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            try (exchange) {
                InputStream body = exchange.getRequestBody();
                if ("gzip".equalsIgnoreCase(exchange.getRequestHeaders().getFirst("Content-Encoding"))) {
                    body = new GZIPInputStream(body);
                }
                requests.add(new CapturedRequest(
                        exchange.getRequestURI().getPath(), new String(body.readAllBytes(), StandardCharsets.UTF_8)));
                byte[] response = "{\"status\":1}".getBytes(StandardCharsets.UTF_8);
                exchange.getResponseHeaders().set("Content-Type", "application/json");
                exchange.sendResponseHeaders(200, response.length);
                exchange.getResponseBody().write(response);
            }
        });
        server.start();

        try {
            contextRunner
                    .withPropertyValues(
                            "posthog.enabled=true",
                            "posthog.api-key=phc_test_only",
                            "posthog.host=http://127.0.0.1:"
                                    + server.getAddress().getPort())
                    .run(context -> {
                        assertThat(context).hasNotFailed();
                        assertThat(context).hasSingleBean(PostHogInterface.class);
                        assertThat(context).hasSingleBean(ContractAddedPostHogListener.class);
                        assertThat(context).hasSingleBean(TenantCountPostHogListener.class);

                        context.getBean(ContractAddedPostHogListener.class)
                                .handle(new ContractAddedEvent(10L, 20L, 30L, 40L, BillingCycle.ONE_TIME, 2_000_000L));
                        when(context.getBean(TenantCountReader.class).findRegisteredTenantCount(20L))
                                .thenReturn(Optional.of(3L));
                        context.getBean(TenantCountPostHogListener.class).onUserLoggedIn(new UserLoggedInEvent(20L));
                        context.getBean(PostHogInterface.class).flush();

                        CapturedRequest request = requests.poll(5, TimeUnit.SECONDS);
                        assertThat(request).isNotNull();
                        assertThat(request.path()).isEqualTo("/batch");
                        JsonNode batch = new ObjectMapper().readTree(request.body());
                        assertThat(batch.path("api_key").asString()).isEqualTo("phc_test_only");
                        assertThat(batch.path("batch").size()).isEqualTo(2);
                        JsonNode event = batch.path("batch").get(0);
                        assertThat(event.path("event").asString()).isEqualTo("contract_added");
                        assertThat(event.path("distinct_id").asString()).isEqualTo("20");
                        assertThat(event.path("properties")
                                        .path("payment_cycle")
                                        .asString())
                                .isEqualTo("one_time");
                        assertThat(event.path("properties")
                                        .path("rent_amount_bucket")
                                        .asString())
                                .isEqualTo("200_plus");
                        JsonNode update = batch.path("batch").get(1);
                        assertThat(update.path("event").asString()).isEqualTo("$set");
                        assertThat(update.path("distinct_id").asString()).isEqualTo("20");
                        JsonNode personProperties = update.path("properties").path("$set");
                        assertThat(personProperties.size()).isEqualTo(2);
                        assertThat(personProperties.path("user_id").asString()).isEqualTo("20");
                        assertThat(personProperties.path("tenant_count").isNumber())
                                .isTrue();
                        assertThat(personProperties.path("tenant_count").asLong())
                                .isEqualTo(3L);
                        assertThat(personProperties.has("has_tenant")).isFalse();
                        assertThat(request.body()).doesNotContain("room_created");
                        assertThat(requests).isEmpty();
                    });
        } finally {
            server.stop(0);
        }
    }

    private record CapturedRequest(String path, String body) {}
}
