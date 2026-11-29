package com.landy.apis;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.Statement;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.UUID;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import javax.sql.DataSource;

import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;

import com.landy.usecases.auth.application.AuthUseCase;

/**
 * 통합 실행에서 관리자 경로의 인증·오류 응답·접근 로그가 사용자 API가 처리하던 때와 같은지 실제 컨테이너로 확인한다.
 *
 * <p>관리자 경로는 관리자 모듈이, 사용자 경로는 사용자 API가 인증·오류 변환·접근 로그를 맡는다. 같은 오류는 두 경로에서 instance만
 * 다르고 상태·헤더·본문 바이트가 같아야 하므로 사용자 경로 응답과 직접 대조한다. 토큰은 사용자 API 테스트 설정의 {@code jwt.key}로
 * 같은 형식(HMAC, sub·type·iat·exp)으로 서명하고, 사용자 행은 사용자 경로가 만든 것과 같은 모양으로 SQL로 넣는다.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class IntegratedAdminHttpBoundaryTest {

    // 사용자 경로는 web 접근 로그, 관리자 소유 경로는 관리자 접근 로그가 남긴다. 두 logger를 함께 보고 요청당 한 줄인지 확인한다.
    private static final List<String> ACCESS_LOG_LOGGERS = List.of(
            "com.landy.web.global.logging.RequestLoggingFilter",
            "com.landy.admin.global.logging.AdminRequestLoggingFilter");
    private static final String TRACE_ID_HEADER = "X-Request-Id";

    @LocalServerPort
    private int port;

    @Autowired
    private DataSource dataSource;

    @Value("${jwt.key}")
    private String jwtKey;

    /** 사용자 API 공통 인증이 호출하는 공개 인증 계약이다. 관리자 소유 경로에서는 호출되지 않아야 한다. */
    @MockitoSpyBean
    private AuthUseCase authUseCase;

    @Test
    void adminAndCallbackPathsSkipTheUserApiAuthenticationWhileUserPathsKeepIt() throws Exception {
        long admin = insertUser("VERIFIED", "ADMIN", false);
        clearInvocations(authUseCase);

        assertThat(call("GET", "/v1/admin/users", bearer(admin)).statusCode()).isEqualTo(200);
        assertThat(call("GET", "/v1/admin/users", null).statusCode()).isEqualTo(401);
        HttpResponse<String> callback =
                call("POST", "/internal/v1/contract-ocr/tasks/00000000-0000-0000-0000-000000000000/claim", null);
        // worker callback은 사용자 토큰 대신 서명으로만 인증한다.
        assertThat(callback.statusCode()).isEqualTo(401);
        assertThat(callback.body()).contains("/problems/contract-ocr-callback-unauthorized");
        verifyNoInteractions(authUseCase);

        String userToken = bearer(admin);
        assertThat(call("GET", "/v1/me", userToken).statusCode()).isEqualTo(200);
        verify(authUseCase).authenticate(userToken.substring("Bearer ".length()), false);
        // 공개 경로는 두 인증 모두 거치지 않고 handler의 본문 검증까지 간다(인증 오류 401이 아니다).
        clearInvocations(authUseCase);
        HttpResponse<String> bootstrap = call("POST", "/app/bootstrap", null);
        assertThat(bootstrap.statusCode()).isEqualTo(400);
        assertThat(bootstrap.body()).contains("/problems/request-body-invalid");
        verify(authUseCase, never()).authenticate(anyString(), anyBoolean());
    }

    @Test
    void missingTokenIsRejectedLikeTheUserApiBeforeAnyLookup() throws Exception {
        assertSameProblem(call("GET", "/v1/admin/users", null), call("GET", "/v1/me", null), 401);
        assertThat(call("GET", "/v1/admin/users", null).body())
                .contains("\"type\":\"/problems/access-token-missing\"")
                .contains("\"instance\":\"/v1/admin/users\"");
    }

    @Test
    void invalidAndRefreshTokensAreRejectedLikeTheUserApi() throws Exception {
        long admin = insertUser("VERIFIED", "ADMIN", false);
        assertSameProblem(call("GET", "/v1/admin/users", "Bearer a.b.c"), call("GET", "/v1/me", "Bearer a.b.c"), 401);
        String refresh = "Bearer " + token(admin, "REFRESH");
        assertSameProblem(call("GET", "/v1/admin/users", refresh), call("GET", "/v1/me", refresh), 401);
        assertThat(call("GET", "/v1/admin/users", refresh).body()).contains("/problems/access-token-invalid");
    }

    @Test
    void nonAdminIsForbidden() throws Exception {
        long member = insertUser("ONBOARDED", "USER", false);

        HttpResponse<String> response = call("GET", "/v1/admin/users", bearer(member));

        assertThat(response.statusCode()).isEqualTo(403);
        assertThat(response.headers().firstValue("Content-Type")).hasValue("application/problem+json");
        assertThat(response.body())
                // 사용자 API와 같은 Boot 매퍼가 쓰는 바이트 그대로다(키 순서 포함).
                .isEqualTo("{\"detail\":\"관리자 권한이 필요합니다.\",\"instance\":\"/v1/admin/users\",\"status\":403,"
                        + "\"title\":\"Forbidden\",\"type\":\"/problems/admin-forbidden\"}");
    }

    @Test
    void draftUserIsAskedForPhoneVerificationEvenWhenAdmin() throws Exception {
        long draftAdmin = insertUser("DRAFT", "ADMIN", false);

        assertSameProblem(
                call("GET", "/v1/admin/users", bearer(draftAdmin)), call("GET", "/v1/me", bearer(draftAdmin)), 403);
        assertThat(call("GET", "/v1/admin/users", bearer(draftAdmin)).body())
                .contains("/problems/phone-verification-required");
    }

    @Test
    void deletedUserIsNotFound() throws Exception {
        long removed = insertUser("VERIFIED", "ADMIN", true);

        assertSameProblem(call("GET", "/v1/admin/users", bearer(removed)), call("GET", "/v1/me", bearer(removed)), 404);
        assertThat(call("GET", "/v1/admin/users", bearer(removed)).body()).contains("/problems/user-not-found");
    }

    @Test
    void unsupportedRequestAndResponseMediaTypesAreTheSameClientErrorsOnBothPaths() throws Exception {
        long admin = insertUser("VERIFIED", "ADMIN", false);

        // 예전에는 두 경로 모두 처리되지 않은 예외(500)였다.
        assertSameProblem(
                send("PATCH", "/v1/admin/users/" + admin + "/role", bearer(admin), "text/plain", null),
                send("PATCH", "/v1/me/notification", bearer(admin), "text/plain", null),
                415);
        assertThat(send("PATCH", "/v1/me/notification", bearer(admin), "text/plain", null)
                        .body())
                .contains("/problems/unsupported-media-type");
        assertSameProblem(
                send("GET", "/v1/admin/users", bearer(admin), null, "text/plain"),
                send("GET", "/v1/me", bearer(admin), null, "text/plain"),
                406);
        assertThat(send("GET", "/v1/me", bearer(admin), null, "text/plain").body())
                .contains("/problems/not-acceptable");
    }

    @Test
    void unknownAdminPathAndWrongMethodKeepTheCommonProblems() throws Exception {
        assertSameProblem(call("GET", "/v1/admin/no-such", null), call("GET", "/v1/no-such", null), 404);
        assertThat(call("GET", "/v1/admin/no-such", null).body()).contains("/problems/not-found");
        // 경로는 있지만 메서드가 다르면 인증 전에 405가 된다.
        assertSameProblem(call("PUT", "/v1/admin/users", null), call("PUT", "/v1/me", null), 405);
        assertThat(call("PUT", "/v1/admin/users", null).body()).contains("/problems/method-not-allowed");
    }

    @Test
    void everyAdminRequestLeavesExactlyOneAccessLogLineWithItsContext() throws Exception {
        long member = insertUser("VERIFIED", "USER", false);
        long admin = insertUser("VERIFIED", "ADMIN", false);
        String nginxRequestId = "0123456789abcdef0123456789abcdef";

        assertSingleAccessLog("GET", "/v1/admin/users", null, null, "GET /v1/admin/users 401", null);
        assertSingleAccessLog(
                "GET", "/v1/admin/users", bearer(member), null, "GET /v1/admin/users 403", Long.toString(member));
        assertSingleAccessLog(
                "GET",
                "/v1/admin/users?page=1&size=5&secret=x",
                bearer(admin),
                nginxRequestId,
                "GET /v1/admin/users?page=1&size=5 200",
                Long.toString(admin));
        assertSingleAccessLog("GET", "/v1/admin/no-such", null, null, "GET /v1/admin/no-such 404", null);
        assertSingleAccessLog("PUT", "/v1/admin/users", null, null, "PUT /v1/admin/users 405", null);
        assertSingleAccessLog(
                "POST",
                "/internal/v1/contract-ocr/tasks/00000000-0000-0000-0000-000000000000/claim",
                null,
                null,
                "POST /internal/v1/contract-ocr/tasks/00000000-0000-0000-0000-000000000000/claim 401",
                null);
        // 사용자 경로도 여전히 한 줄이다.
        assertSingleAccessLog("GET", "/v1/me", null, null, "GET /v1/me 401", null);
    }

    private void assertSingleAccessLog(
            String method,
            String pathAndQuery,
            String authorization,
            String inboundRequestId,
            String expectedPrefix,
            String expectedUserId)
            throws Exception {
        List<Logger> accessLoggers = ACCESS_LOG_LOGGERS.stream()
                .map(name -> (Logger) LoggerFactory.getLogger(name))
                .toList();
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        accessLoggers.forEach(logger -> logger.addAppender(appender));
        HttpResponse<String> response;
        try {
            response = call(method, pathAndQuery, authorization, inboundRequestId);
            awaitAtLeastOne(appender);
            // 늦게 남는 두 번째 줄이 있는지 확인할 시간을 둔다.
            Thread.sleep(200);
        } finally {
            accessLoggers.forEach(logger -> logger.detachAppender(appender));
        }

        String traceId = response.headers().firstValue(TRACE_ID_HEADER).orElseThrow();
        if (inboundRequestId != null) {
            assertThat(traceId).isEqualTo(inboundRequestId);
        } else {
            assertThat(UUID.fromString(traceId).toString()).isEqualTo(traceId);
        }
        List<ILoggingEvent> events = new ArrayList<>(appender.list);
        assertThat(events).as(pathAndQuery).singleElement().satisfies(event -> {
            assertThat(event.getFormattedMessage())
                    .startsWith(expectedPrefix + " (")
                    .endsWith("ms)");
            assertThat(event.getMDCPropertyMap()).containsEntry("traceId", traceId);
            if (expectedUserId == null) {
                assertThat(event.getMDCPropertyMap()).doesNotContainKey("userId");
            } else {
                assertThat(event.getMDCPropertyMap()).containsEntry("userId", expectedUserId);
            }
        });
    }

    private static void awaitAtLeastOne(ListAppender<ILoggingEvent> appender) throws InterruptedException {
        long deadline = System.nanoTime() + 5_000_000_000L;
        while (appender.list.isEmpty() && System.nanoTime() < deadline) {
            Thread.sleep(10);
        }
    }

    /** 같은 오류는 관리자 경로와 사용자 경로에서 instance만 다르고 상태·Content-Type·본문 바이트가 같다. */
    private static void assertSameProblem(HttpResponse<String> admin, HttpResponse<String> user, int expectedStatus) {
        assertThat(admin.statusCode()).isEqualTo(expectedStatus);
        assertThat(user.statusCode()).isEqualTo(expectedStatus);
        assertThat(admin.headers().firstValue("Content-Type"))
                .isEqualTo(user.headers().firstValue("Content-Type"))
                .hasValue("application/problem+json");
        String userInstance = "\"instance\":\"" + user.uri().getPath() + "\"";
        String adminInstance = "\"instance\":\"" + admin.uri().getPath() + "\"";
        assertThat(user.body()).contains(userInstance);
        assertThat(admin.body()).isEqualTo(user.body().replace(userInstance, adminInstance));
    }

    private HttpResponse<String> call(String method, String pathAndQuery, String authorization) throws Exception {
        return call(method, pathAndQuery, authorization, null);
    }

    private HttpResponse<String> call(String method, String pathAndQuery, String authorization, String requestId)
            throws Exception {
        HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create("http://localhost:" + port + pathAndQuery))
                .method(method, HttpRequest.BodyPublishers.noBody());
        if (authorization != null) {
            builder.header("Authorization", authorization);
        }
        if (requestId != null) {
            builder.header(TRACE_ID_HEADER, requestId);
        }
        try (HttpClient client = HttpClient.newHttpClient()) {
            return client.send(builder.build(), HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        }
    }

    private HttpResponse<String> send(
            String method, String path, String authorization, String contentType, String accept) throws Exception {
        HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
                .method(method, HttpRequest.BodyPublishers.ofString("x"))
                .header("Authorization", authorization);
        if (contentType != null) {
            builder.header("Content-Type", contentType);
        }
        if (accept != null) {
            builder.header("Accept", accept);
        }
        try (HttpClient client = HttpClient.newHttpClient()) {
            return client.send(builder.build(), HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        }
    }

    private String bearer(long userId) throws Exception {
        return "Bearer " + token(userId, "ACCESS");
    }

    /** 사용자 API와 같은 형식의 토큰을 테스트 키로 직접 서명한다. 키 길이(256비트 이상 384비트 미만)에 맞는 HS256이다. */
    private String token(long userId, String type) throws Exception {
        long issuedAt = Instant.now().getEpochSecond();
        Base64.Encoder encoder = Base64.getUrlEncoder().withoutPadding();
        String header = encoder.encodeToString("{\"alg\":\"HS256\"}".getBytes(StandardCharsets.UTF_8));
        String payload = encoder.encodeToString(("{\"sub\":\"" + userId + "\",\"type\":\"" + type + "\",\"iat\":"
                        + issuedAt + ",\"exp\":" + (issuedAt + 600) + "}")
                .getBytes(StandardCharsets.UTF_8));
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(jwtKey.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
        String signature =
                encoder.encodeToString(mac.doFinal((header + "." + payload).getBytes(StandardCharsets.US_ASCII)));
        return header + "." + payload + "." + signature;
    }

    private long insertUser(String status, String role, boolean deleted) throws Exception {
        LocalDateTime now = LocalDateTime.of(2026, 1, 1, 9, 0);
        try (Connection connection = dataSource.getConnection();
                PreparedStatement statement = connection.prepareStatement("""
                        INSERT INTO users (provider, email, user_status, notify_due, notify_overdue,
                                           notify_contract_expiry, role, created_at, updated_at, deleted_at)
                        VALUES ('KAKAO', ?, ?, true, true, true, ?, ?, ?, ?)
                        """, Statement.RETURN_GENERATED_KEYS)) {
            statement.setString(1, UUID.randomUUID() + "@example.com");
            statement.setString(2, status);
            statement.setString(3, role);
            statement.setTimestamp(4, Timestamp.valueOf(now));
            statement.setTimestamp(5, Timestamp.valueOf(now));
            statement.setTimestamp(6, deleted ? Timestamp.valueOf(now) : null);
            statement.executeUpdate();
            try (ResultSet keys = statement.getGeneratedKeys()) {
                keys.next();
                return keys.getLong(1);
            }
        }
    }
}
