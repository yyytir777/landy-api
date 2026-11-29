package com.landy.admin.infra.geocoding;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import com.sun.net.httpserver.HttpServer;

import tools.jackson.databind.json.JsonMapper;

import com.landy.admin.domain.vo.AdminGeocodingResult;

class AdminNaverGeocodingClientTest {
    private HttpServer server;
    private HttpClient http;
    private AdminGeocodingProperties properties;
    private final AtomicInteger requests = new AtomicInteger();
    private String response = "";
    private int status = 200;
    private CountDownLatch bodyRelease;
    private volatile String query;
    private volatile String keyId;
    private volatile String secret;

    @BeforeEach
    void setup() throws Exception {
        properties = new AdminGeocodingProperties();
        properties.setClientId("test-id");
        properties.setClientSecret("test-secret");
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/map-geocode/v2/geocode", exchange -> {
            requests.incrementAndGet();
            query = exchange.getRequestURI().getRawQuery();
            keyId = exchange.getRequestHeaders().getFirst("x-ncp-apigw-api-key-id");
            secret = exchange.getRequestHeaders().getFirst("x-ncp-apigw-api-key");
            byte[] bytes = response.getBytes(StandardCharsets.UTF_8);
            try (exchange) {
                exchange.sendResponseHeaders(status, 0);
                exchange.getResponseBody().flush();
                if (bodyRelease != null) {
                    try {
                        bodyRelease.await(5, TimeUnit.SECONDS);
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                    }
                }
                exchange.getResponseBody().write(bytes);
            }
        });
        server.start();
        http = new AdminGeocodingConfig().adminNaverGeocodingHttpClient(properties);
    }

    @AfterEach
    void cleanup() {
        if (bodyRelease != null) bodyRelease.countDown();
        server.stop(0);
        http.close();
    }

    private AdminNaverGeocodingClient client() {
        return new AdminNaverGeocodingClient(
                http,
                JsonMapper.builder().build(),
                properties,
                URI.create("http://127.0.0.1:" + server.getAddress().getPort()));
    }

    private String single(String x, String y) {
        return "{\"status\":\"OK\",\"meta\":{\"totalCount\":1},\"addresses\":[{\"x\":\"" + x + "\",\"y\":\"" + y
                + "\"}]}";
    }

    @Test
    void mapsLongitudeAndLatitudeAndEncodesAddressWithoutChangingCredentials() {
        response = single("127.03", "37.5");
        AdminGeocodingResult result = client().locate("서울 & A+#");
        assertThat(result.failure()).isNull();
        assertThat(result.latitude()).isEqualTo(37.5);
        assertThat(result.longitude()).isEqualTo(127.03);
        assertThat(query).contains("count=2", "query=%EC%84%9C%EC%9A%B8", "%26", "%2B", "%23");
        assertThat(keyId).isEqualTo("test-id");
        assertThat(secret).isEqualTo("test-secret");
        assertThat(http.followRedirects()).isEqualTo(HttpClient.Redirect.NEVER);
        assertThat(http.connectTimeout()).contains(Duration.ofSeconds(2));
    }

    @ParameterizedTest
    @CsvSource({"31.9,127", "40.1,127", "37,122.9", "37,133.1", "NaN,127", "Infinity,127", "37,-Infinity", "bad,127"})
    void rejectsInvalidOrForeignCoordinates(String y, String x) {
        response = single(x, y);
        assertThat(client().locate("서울").failure()).isEqualTo("INVALID_COORDINATES");
    }

    @ParameterizedTest
    @CsvSource({"32,123", "40,133"})
    void includesDomesticBounds(String y, String x) {
        response = single(x, y);
        assertThat(client().locate("서울").failure()).isNull();
    }

    @Test
    void distinguishesEmptyAmbiguousAndProviderFailures() {
        response = "{\"status\":\"OK\",\"meta\":{\"totalCount\":0},\"addresses\":[]}";
        assertThat(client().locate("서울").failure()).isEqualTo("EMPTY_RESULT");
        response = "{\"status\":\"OK\",\"meta\":{\"totalCount\":2},\"addresses\":[]}";
        assertThat(client().locate("서울").failure()).isEqualTo("AMBIGUOUS_ADDRESS");
        response = "{\"status\":\"INVALID_REQUEST\"}";
        assertThat(client().locate("서울").failure()).isEqualTo("PROVIDER_ERROR");
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "bad json",
                "null",
                "{}",
                "{\"status\":\"OK\",\"meta\":{\"totalCount\":1},\"addresses\":[]}",
                "{\"status\":\"OK\",\"meta\":{\"totalCount\":-1},\"addresses\":[]}"
            })
    void rejectsMalformedResponse(String body) {
        response = body;
        assertThat(client().locate("서울").failure()).isEqualTo("INVALID_RESPONSE");
    }

    @Test
    void skipsNetworkWhenCredentialsOrAddressAreMissing() {
        properties.setClientSecret(" ");
        assertThat(client().hasCredentials()).isFalse();
        assertThat(client().locate("서울").failure()).isEqualTo("GEOCODING_KEY_MISSING");
        properties.setClientSecret("secret");
        assertThat(client().hasCredentials()).isTrue();
        assertThat(client().locate(" ").failure()).isEqualTo("EMPTY_RESULT");
        assertThat(requests).hasValue(0);
    }

    @Test
    void rejectsHttpErrorAndOversizedBody() {
        status = 302;
        assertThat(client().locate("서울").failure()).isEqualTo("HTTP_ERROR");
        status = 200;
        response = " ".repeat(1_048_577);
        assertThat(client().locate("서울").failure()).isEqualTo("INVALID_RESPONSE");
    }

    @Test
    void timeoutCoversBodyAfterHeadersHaveArrived() {
        bodyRelease = new CountDownLatch(1);
        response = single("127", "37.5");
        properties.setRequestTimeout(Duration.ofMillis(150));
        long started = System.nanoTime();
        assertThat(client().locate("서울").failure()).isEqualTo("NETWORK_ERROR");
        assertThat(Duration.ofNanos(System.nanoTime() - started)).isLessThan(Duration.ofSeconds(2));
        assertThat(requests).hasValue(1);
    }

    @Test
    void reportsNetworkFailure() {
        server.stop(0);
        assertThat(client().locate("서울").failure()).isEqualTo("NETWORK_ERROR");
    }
}
