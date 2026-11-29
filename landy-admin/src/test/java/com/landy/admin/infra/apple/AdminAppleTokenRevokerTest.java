package com.landy.admin.infra.apple;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

import io.micrometer.observation.ObservationRegistry;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import com.landy.admin.global.exception.AdminErrorCode;
import com.landy.admin.global.exception.AdminException;

/** Apple 철회 요청의 form·client secret 형식과 실패 변환을 실제 로컬 서버로 검증한다. 외부 공급자는 호출하지 않는다. */
class AdminAppleTokenRevokerTest {

    // 테스트 설정(oauth.apple.private-key-base64)과 같은 P-256 PKCS#8 키다.
    private static final String PRIVATE_KEY =
            "MIGHAgEAMBMGByqGSM49AgEGCCqGSM49AwEHBG0wawIBAQQgJI4XUZPWbCaRjtVkIsfSnxizxUhciTuwmE6S3NVIWM6hRANCAAT39u6wNYdT"
                    + "1kmhpZNXCWRTcTM36FKL3fSrLX7+pi5KBT2FjjncUdbsrzOUyQngSUF2SIJw0nKSCKn3mVyzSnI2";
    private static final Instant NOW = Instant.parse("2026-10-01T01:00:00.750Z");

    private final AdminAppleProperties properties = new AdminAppleProperties(
            "com.landy.test", "TESTTEAM", "TESTKEY", PRIVATE_KEY, "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=");

    private HttpServer server;
    private AdminAppleTokenRevoker revoker;

    @BeforeEach
    void setUp() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.start();
        AdminAppleClientSecretGenerator generator =
                new AdminAppleClientSecretGenerator(properties, Clock.fixed(NOW, ZoneId.of("Asia/Seoul")));
        revoker = new AdminAppleTokenRevoker(
                properties, generator, "http://127.0.0.1:" + server.getAddress().getPort(), ObservationRegistry.NOOP);
    }

    @AfterEach
    void tearDown() {
        server.stop(0);
    }

    @Test
    @DisplayName("철회는 Apple form 본문을 같은 필드 순서로 보내고 client secret은 Apple 형식의 ES256 JWT다")
    void postsRevokeFormWithAppleClientSecret() {
        AtomicReference<String> contentType = new AtomicReference<>();
        AtomicReference<String> body = new AtomicReference<>();
        server.createContext("/auth/revoke", exchange -> {
            contentType.set(exchange.getRequestHeaders().getFirst("Content-Type"));
            body.set(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            respond(exchange, 200);
        });

        revoker.revoke("apple-refresh-token");

        assertThat(contentType.get()).startsWith("application/x-www-form-urlencoded");
        Map<String, String> form = form(body.get());
        assertThat(form.keySet()).containsExactly("client_id", "client_secret", "token", "token_type_hint");
        assertThat(form)
                .containsEntry("client_id", "com.landy.test")
                .containsEntry("token", "apple-refresh-token")
                .containsEntry("token_type_hint", "refresh_token");
        String[] secret = form.get("client_secret").split("\\.");
        assertThat(secret).hasSize(3);
        JsonMapper json = JsonMapper.builder().build();
        JsonNode header = json.readTree(decode(secret[0]));
        JsonNode claims = json.readTree(decode(secret[1]));
        assertThat(header.path("kid").asString()).isEqualTo("TESTKEY");
        assertThat(header.path("alg").asString()).isEqualTo("ES256");
        // iat는 초 단위로 자르고 exp는 5분 뒤다.
        long issuedAt = NOW.getEpochSecond();
        assertThat(claims.path("iss").asString()).isEqualTo("TESTTEAM");
        assertThat(claims.path("sub").asString()).isEqualTo("com.landy.test");
        JsonNode audience = claims.path("aud");
        if (audience.isArray()) {
            assertThat(audience.size()).isEqualTo(1);
        }
        assertThat(audience.isArray() ? audience.path(0).asString() : audience.asString())
                .isEqualTo("https://appleid.apple.com");
        assertThat(claims.path("iat").isIntegralNumber()).isTrue();
        assertThat(claims.path("exp").isIntegralNumber()).isTrue();
        assertThat(claims.path("iat").asLong()).isEqualTo(issuedAt);
        assertThat(claims.path("exp").asLong()).isEqualTo(issuedAt + 300);
    }

    @Test
    @DisplayName("공급자 오류 응답은 Apple 연결 해제 실패로 바꾼다")
    void providerErrorBecomesRevocationFailure() {
        server.createContext("/auth/revoke", exchange -> respond(exchange, 400));

        assertThatThrownBy(() -> revoker.revoke("apple-refresh-token"))
                .isInstanceOf(AdminException.class)
                .extracting("errorCode")
                .isEqualTo(AdminErrorCode.APPLE_TOKEN_REVOCATION_FAILED);
    }

    @Test
    @DisplayName("전송 실패도 Apple 연결 해제 실패로 바꾼다")
    void transportFailureBecomesRevocationFailure() {
        server.stop(0);

        assertThatThrownBy(() -> revoker.revoke("apple-refresh-token"))
                .isInstanceOf(AdminException.class)
                .extracting("errorCode")
                .isEqualTo(AdminErrorCode.APPLE_TOKEN_REVOCATION_FAILED);
    }

    @Test
    @DisplayName("Apple 설정 값이 비어 있으면 기동을 실패시킨다")
    void blankAppleSettingFailsFast() {
        assertThatThrownBy(() -> new AdminAppleProperties(
                        "com.landy.test", "TESTTEAM", " ", PRIVATE_KEY, "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA="))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Apple key id must not be blank");
        assertThatThrownBy(() -> new AdminAppleClientSecretGenerator(
                        new AdminAppleProperties("c", "t", "k", "bm90LWEta2V5", "AAAA"), Clock.systemUTC()))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Invalid Apple private key");
    }

    private static Map<String, String> form(String body) {
        Map<String, String> fields = new LinkedHashMap<>();
        for (String pair : body.split("&")) {
            String[] keyValue = pair.split("=", 2);
            fields.put(
                    URLDecoder.decode(keyValue[0], StandardCharsets.UTF_8),
                    URLDecoder.decode(keyValue[1], StandardCharsets.UTF_8));
        }
        return fields;
    }

    private static String decode(String segment) {
        return new String(Base64.getUrlDecoder().decode(segment), StandardCharsets.UTF_8);
    }

    private static void respond(HttpExchange exchange, int status) throws IOException {
        exchange.sendResponseHeaders(status, -1);
        exchange.close();
    }
}
