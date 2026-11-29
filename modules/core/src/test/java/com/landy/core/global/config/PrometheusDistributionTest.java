package com.landy.core.global.config;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Map;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.boot.micrometer.metrics.autoconfigure.MetricsProperties;
import org.springframework.boot.micrometer.metrics.autoconfigure.PropertiesMeterFilter;
import org.springframework.core.io.ClassPathResource;
import org.springframework.mock.env.MockEnvironment;

import io.micrometer.core.instrument.Timer;
import io.micrometer.prometheusmetrics.PrometheusConfig;
import io.micrometer.prometheusmetrics.PrometheusMeterRegistry;

class PrometheusDistributionTest {

    @Test
    void populatedHttpHistogramsLeaveRoomForOtherMetricsInOneMegabyteScrape() throws Exception {
        PrometheusMeterRegistry registry = productionRegistry();
        try {
            // 운영에서 확인한 127개 method/status/uri 조합. 나머지 JVM·DB 지표를 위한 250KB를 남긴다.
            for (int index = 0; index < 127; index++) {
                Timer timer = registry.timer(
                        "http.server.requests",
                        "method",
                        "GET",
                        "status",
                        "200",
                        "outcome",
                        "SUCCESS",
                        "error",
                        "none",
                        "exception",
                        "none",
                        "uri",
                        "/v1/properties/{propertyId}/rooms/{roomId}/billing/" + index);
                timer.record(Duration.ofMillis(35));
            }

            String scrape = registry.scrape();
            assertThat(scrape.getBytes(StandardCharsets.UTF_8).length).isLessThan(750_000);
            assertThat(scrape.lines().filter(line -> line.startsWith("http_server_requests_seconds_count{")))
                    .hasSize(127);
            assertThat(scrape).contains("# TYPE http_server_requests_seconds histogram");
        } finally {
            registry.close();
        }
    }

    @Test
    void exportsCumulativeBucketsForFastAndSlowPercentilesWithoutLosingTotals() throws Exception {
        PrometheusMeterRegistry registry = productionRegistry();
        try {
            Timer fast = registry.timer("http.server.requests", "uri", "/fast");
            Timer slow = registry.timer("http.server.requests", "uri", "/slow");
            for (int index = 1; index <= 100; index++) {
                fast.record(Duration.ofMillis(index <= 94 ? 20 : index <= 98 ? 32 : 48));
                slow.record(Duration.ofMillis(index <= 94 ? 500 : index <= 98 ? 1800 : 45000));
            }

            String scrape = registry.scrape();
            Map<Double, Double> fastBuckets = buckets(scrape, "/fast");
            Map<Double, Double> slowBuckets = buckets(scrape, "/slow");
            // p95/p99가 놓인 유한 구간을 보존한다. Prometheus는 이 구간 안에서 보간한다.
            assertQuantileBracket(fastBuckets, 0.95, 0.030, 0.035);
            assertQuantileBracket(fastBuckets, 0.99, 0.045, 0.050);
            assertQuantileBracket(slowBuckets, 0.95, 1.0, 2.0);
            assertQuantileBracket(slowBuckets, 0.99, 30.0, 60.0);
            assertThat(fastBuckets).containsKeys(0.05, 0.1, 0.2, 0.5, 1.0, 2.0, 5.0);
            assertThat(fastBuckets.get(Double.POSITIVE_INFINITY)).isEqualTo(100);
            assertThat(slowBuckets.get(Double.POSITIVE_INFINITY)).isEqualTo(100);
            assertThat(scrape)
                    .contains("http_server_requests_seconds_count{uri=\"/fast\"} 100")
                    .contains("http_server_requests_seconds_sum{uri=\"/fast\"}")
                    .contains("http_server_requests_seconds_max{uri=\"/fast\"}")
                    .doesNotContain("quantile=");
        } finally {
            registry.close();
        }
    }

    private static PrometheusMeterRegistry productionRegistry() throws Exception {
        MockEnvironment environment = new MockEnvironment();
        new YamlPropertySourceLoader()
                .load("prod", new ClassPathResource("application-prod.yml"))
                .forEach(source -> environment.getPropertySources().addLast(source));
        MetricsProperties properties = Binder.get(environment)
                .bind("management.metrics", MetricsProperties.class)
                .get();
        PrometheusMeterRegistry registry = new PrometheusMeterRegistry(PrometheusConfig.DEFAULT);
        registry.config().meterFilter(new PropertiesMeterFilter(properties));
        return registry;
    }

    private static Map<Double, Double> buckets(String scrape, String uri) {
        Pattern bucket = Pattern.compile(
                "http_server_requests_seconds_bucket\\{uri=\"" + Pattern.quote(uri) + "\",le=\"([^\"]+)\"} ([^\\s]+)");
        Matcher matcher = bucket.matcher(scrape);
        Map<Double, Double> buckets = new TreeMap<>();
        while (matcher.find()) {
            double bound =
                    matcher.group(1).equals("+Inf") ? Double.POSITIVE_INFINITY : Double.parseDouble(matcher.group(1));
            buckets.put(bound, Double.parseDouble(matcher.group(2)));
        }
        return buckets;
    }

    private static void assertQuantileBracket(
            Map<Double, Double> buckets, double quantile, double lower, double upper) {
        assertThat(buckets).containsKeys(lower, upper, Double.POSITIVE_INFINITY);
        double rank = quantile * buckets.get(Double.POSITIVE_INFINITY);
        assertThat(buckets.get(lower)).isLessThan(rank);
        assertThat(buckets.get(upper)).isGreaterThanOrEqualTo(rank);
    }
}
