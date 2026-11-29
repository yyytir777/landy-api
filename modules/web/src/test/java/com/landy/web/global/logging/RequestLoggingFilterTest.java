package com.landy.web.global.logging;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.util.List;
import java.util.UUID;

import jakarta.servlet.FilterChain;

import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.HandlerMapping;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;

import com.landy.web.global.config.ExcludedPathPatterns;
import com.landy.web.global.presentation.paging.PaginationRequest;

class RequestLoggingFilterTest {

    private static final String TRACE_ID_HEADER = "X-Request-Id";

    private static final ExcludedPathPatterns NO_EXCLUDED_PATHS = new ExcludedPathPatterns(List.of());

    private final RequestLoggingFilter filter = new RequestLoggingFilter(NO_EXCLUDED_PATHS);

    @Test
    void generatesAndReturnsFullUuidWhenInboundTraceIdIsAbsent() throws Exception {
        String[] captured = new String[1];
        MockHttpServletResponse response = new MockHttpServletResponse();

        filter.doFilter(new MockHttpServletRequest("GET", "/v1/me"), response, capturing(captured));

        assertFullUuid(captured[0]);
        assertThat(response.getHeader(TRACE_ID_HEADER)).isEqualTo(captured[0]);
    }

    @Test
    void clearsContextSoItDoesNotLeakToTheNextRequestOnTheSameThread() throws Exception {
        filter.doFilter(new MockHttpServletRequest("GET", "/v1/me"), new MockHttpServletResponse(), (req, res) -> {
            MDC.put("userId", "42");
        });

        assertThat(MDC.get("traceId")).isNull();
        assertThat(MDC.get("userId")).isNull();
    }

    @Test
    void reusesAndReturnsExactNginxRequestIdSoRequestSpansStayConnected() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/v1/me");
        String nginxRequestId = "0123456789abcdef0123456789abcdef";
        request.addHeader(TRACE_ID_HEADER, nginxRequestId);
        String[] captured = new String[1];
        MockHttpServletResponse response = new MockHttpServletResponse();

        filter.doFilter(request, response, capturing(captured));

        assertThat(captured[0]).isEqualTo(nginxRequestId);
        assertThat(response.getHeader(TRACE_ID_HEADER)).isEqualTo(nginxRequestId);
    }

    @Test
    void acceptsHexDigitBoundaryValuesAtTheExactNginxLength() throws Exception {
        assertInboundTraceIdIsReused("0".repeat(32));
        assertInboundTraceIdIsReused("f".repeat(32));
    }

    @Test
    void rejectsInboundTraceIdsOutsideTheExactNginxLength() throws Exception {
        assertInboundTraceIdIsRejected("a".repeat(31));
        assertInboundTraceIdIsRejected("a".repeat(33));
    }

    @Test
    void rejectsNonHexTraceIdsEvenAtTheExactNginxLength() throws Exception {
        assertInboundTraceIdIsRejected("0".repeat(31) + "g");
        assertInboundTraceIdIsRejected("F".repeat(32));
    }

    @Test
    void rejectsControlCharactersEvenAtTheExactNginxLength() throws Exception {
        for (int character : new int[] {'\r', '\n', 0, '\t', 0x1B, 0x85, 0x2028, 0x2029}) {
            assertInboundTraceIdIsRejected(traceIdWithMiddleCharacter(character));
        }
        assertInboundTraceIdIsRejected(traceIdWithMiddleCharacter(','));
    }

    @Test
    void rejectsEmptyAndProxySentinelTraceIds() throws Exception {
        assertInboundTraceIdIsRejected("-");
        assertInboundTraceIdIsRejected("");
        assertInboundTraceIdIsRejected("00000000-0000-0000-0000-000000000000");
    }

    @Test
    void returnsResolvedTraceIdEvenWhenTheFilterChainFails() {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/v1/me");
        MockHttpServletResponse response = new MockHttpServletResponse();
        String[] captured = new String[1];

        assertThatThrownBy(() -> filter.doFilter(request, response, (req, res) -> {
                    captured[0] = MDC.get("traceId");
                    MDC.put("userId", "42");
                    throw new IllegalStateException("chain blew up");
                }))
                .isInstanceOf(IllegalStateException.class);

        assertFullUuid(captured[0]);
        assertThat(response.getHeader(TRACE_ID_HEADER)).isEqualTo(captured[0]);
        assertThat(MDC.get("traceId")).isNull();
        assertThat(MDC.get("userId")).isNull();
    }

    @Test
    void skipsHealthCheckAndMetricsPaths() {
        assertThat(filter.shouldNotFilter(new MockHttpServletRequest("GET", "/actuator/health/liveness")))
                .isTrue();
        assertThat(filter.shouldNotFilter(new MockHttpServletRequest("GET", "/actuator/prometheus")))
                .isTrue();
        assertThat(filter.shouldNotFilter(new MockHttpServletRequest("GET", "/v1/me")))
                .isFalse();
    }

    @Test
    void skipsPathsAnotherModuleLogsWithTheParsedPathAndLeavesEveryOtherPath() throws Exception {
        RequestLoggingFilter sharedServletFilter =
                new RequestLoggingFilter(new ExcludedPathPatterns(List.of("/v1/other-module/**", "/internal/v1/x/**")));

        assertThat(sharedServletFilter.shouldNotFilter(new MockHttpServletRequest("GET", "/v1/other-module/users")))
                .isTrue();
        assertThat(sharedServletFilter.shouldNotFilter(new MockHttpServletRequest("POST", "/internal/v1/x/tasks/1")))
                .isTrue();
        assertThat(sharedServletFilter.shouldNotFilter(new MockHttpServletRequest("GET", "/v1/other%2Dmodule/users")))
                .isTrue();
        assertThat(sharedServletFilter.shouldNotFilter(new MockHttpServletRequest("GET", "/v1/other-module;x/users")))
                .isTrue();
        assertThat(sharedServletFilter.shouldNotFilter(new MockHttpServletRequest("GET", "/v1/other-modules")))
                .isFalse();
        assertThat(sharedServletFilter.shouldNotFilter(new MockHttpServletRequest("GET", "/v1/me")))
                .isFalse();

        List<ILoggingEvent> events = captureWhile(() -> sharedServletFilter.doFilter(
                new MockHttpServletRequest("GET", "/v1/other-module/users"),
                new MockHttpServletResponse(),
                (req, res) -> assertThat(MDC.get("traceId")).isNull()));
        assertThat(events).isEmpty();
    }

    @Test
    void skipsCorsPreflight() {
        assertThat(filter.shouldNotFilter(new MockHttpServletRequest("OPTIONS", "/v1/me")))
                .isTrue();
    }

    @Test
    void logsMethodTargetStatusAndDuration() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/v1/tenants");
        request.setQueryString("propertyId=3");
        request.setAttribute(HandlerMapping.BEST_MATCHING_HANDLER_ATTRIBUTE, handler("handle", Long.class));
        MockHttpServletResponse response = new MockHttpServletResponse();
        response.setStatus(404);

        List<ILoggingEvent> events = captureWhile(() -> filter.doFilter(request, response, (req, res) -> {}));

        assertThat(events).singleElement().satisfies(event -> {
            assertThat(event.getLevel()).isEqualTo(Level.INFO);
            assertThat(event.getFormattedMessage()).matches("GET /v1/tenants\\?propertyId=3 404 \\(\\d+ms\\)");
        });
    }

    @Test
    void omitsQueryStringWhenNoServiceApiHandlerWasMapped() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/wp-login.php");
        request.setQueryString("redirect=https://attacker.example");

        List<ILoggingEvent> events =
                captureWhile(() -> filter.doFilter(request, new MockHttpServletResponse(), (req, res) -> {}));

        assertThat(events)
                .singleElement()
                .satisfies(event -> assertThat(event.getFormattedMessage())
                        .contains("GET /wp-login.php ")
                        .doesNotContain("redirect="));
    }

    @Test
    void omitsQueryStringForMappedHandlersOutsideTheLandyApplication() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/error");
        request.setQueryString("detail=not-for-logging");
        request.setAttribute(
                HandlerMapping.BEST_MATCHING_HANDLER_ATTRIBUTE,
                new HandlerMethod(new Object(), Object.class.getDeclaredMethod("toString")));

        List<ILoggingEvent> events =
                captureWhile(() -> filter.doFilter(request, new MockHttpServletResponse(), (req, res) -> {}));

        assertThat(events)
                .singleElement()
                .satisfies(event -> assertThat(event.getFormattedMessage())
                        .contains("GET /error ")
                        .doesNotContain("detail="));
    }

    @Test
    void logsOnlyQueryParametersDeclaredByTheMappedHandler() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/v1/tenants");
        request.setQueryString("propertyId=3&attackerPayload=do-not-log");
        request.setAttribute(HandlerMapping.BEST_MATCHING_HANDLER_ATTRIBUTE, handler("handle", Long.class));

        List<ILoggingEvent> events =
                captureWhile(() -> filter.doFilter(request, new MockHttpServletResponse(), (req, res) -> {}));

        assertThat(events)
                .singleElement()
                .satisfies(event -> assertThat(event.getFormattedMessage())
                        .contains("GET /v1/tenants?propertyId=3 ")
                        .doesNotContain("attackerPayload")
                        .doesNotContain("do-not-log"));
    }

    @Test
    void preservesEncodedDuplicateAndEmptyDeclaredQueryValues() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/v1/example");
        request.setQueryString("propertyId=%ED%95%9C%EA%B8%80+value&propertyId=two%26three&scope=&ignored=value");
        request.setAttribute(
                HandlerMapping.BEST_MATCHING_HANDLER_ATTRIBUTE, handler("query", String.class, String.class));

        List<ILoggingEvent> events =
                captureWhile(() -> filter.doFilter(request, new MockHttpServletResponse(), (req, res) -> {}));

        assertThat(events)
                .singleElement()
                .satisfies(event -> assertThat(event.getFormattedMessage())
                        .contains("/v1/example?propertyId=%ED%95%9C%EA%B8%80+value&propertyId=two%26three&scope= ")
                        .doesNotContain("ignored"));
    }

    @Test
    void logsStandardPagingQueryParameters() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/v1/notifications");
        request.setQueryString("page=2&size=20&sort=createdAt%2Cdesc&cursor=secret");
        request.setAttribute(HandlerMapping.BEST_MATCHING_HANDLER_ATTRIBUTE, handler("page", PaginationRequest.class));

        List<ILoggingEvent> events =
                captureWhile(() -> filter.doFilter(request, new MockHttpServletResponse(), (req, res) -> {}));

        assertThat(events)
                .singleElement()
                .satisfies(event -> assertThat(event.getFormattedMessage())
                        .contains("/v1/notifications?page=2&size=20&sort=createdAt%2Cdesc ")
                        .doesNotContain("cursor"));
    }

    @Test
    void omitsQueryOfArgumentTypesUnknownToWeb() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/v1/notifications");
        request.setQueryString("cursor=next&limit=5");
        request.setAttribute(HandlerMapping.BEST_MATCHING_HANDLER_ATTRIBUTE, handler("cursor", CursorPage.class));

        List<ILoggingEvent> events =
                captureWhile(() -> filter.doFilter(request, new MockHttpServletResponse(), (req, res) -> {}));

        assertThat(events)
                .singleElement()
                .satisfies(event -> assertThat(event.getFormattedMessage())
                        .contains("GET /v1/notifications ")
                        .doesNotContain("cursor"));
    }

    @Test
    void logsDeclaredQueryValues() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/v1/admin/properties");
        request.setQueryString("keyword=서울+강남&roomNumber=101%ED%98%B8&access_token=secret-token&errorCode=FCM_FAILED");
        request.setAttribute(
                HandlerMapping.BEST_MATCHING_HANDLER_ATTRIBUTE,
                handler("declaredValues", String.class, String.class, String.class, String.class));

        List<ILoggingEvent> events =
                captureWhile(() -> filter.doFilter(request, new MockHttpServletResponse(), (req, res) -> {}));

        assertThat(events)
                .singleElement()
                .satisfies(event -> assertThat(event.getFormattedMessage())
                        .contains("keyword=%EC%84%9C%EC%9A%B8+%EA%B0%95%EB%82%A8")
                        .contains("roomNumber=101%ED%98%B8")
                        .contains("access_token=secret-token")
                        .contains("errorCode=FCM_FAILED"));
    }

    @Test
    void safelyEncodesControlCharactersAndOmitsMalformedPercentEncoding() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/v1/example");
        request.setQueryString("propertyId=first\nforged&scope=%invalid&keyword=%also-invalid");
        request.setAttribute(
                HandlerMapping.BEST_MATCHING_HANDLER_ATTRIBUTE,
                handler("queryWithMalformedValue", String.class, String.class, String.class));

        List<ILoggingEvent> events =
                captureWhile(() -> filter.doFilter(request, new MockHttpServletResponse(), (req, res) -> {}));

        assertThat(events)
                .singleElement()
                .satisfies(event -> assertThat(event.getFormattedMessage())
                        .contains("propertyId=first%0Aforged")
                        .doesNotContain("\n")
                        .doesNotContain("scope=")
                        .doesNotContain("keyword="));
    }

    @Test
    void capsQueryAndFinalRequestTargetLength() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/v1/example");
        request.setQueryString("propertyId=" + "x".repeat(5_000));
        request.setAttribute(HandlerMapping.BEST_MATCHING_HANDLER_ATTRIBUTE, handler("handle", Long.class));

        List<ILoggingEvent> queryEvents =
                captureWhile(() -> filter.doFilter(request, new MockHttpServletResponse(), (req, res) -> {}));

        assertThat(queryEvents).singleElement().satisfies(event -> {
            assertThat(event.getFormattedMessage()).contains("...").doesNotContain("x".repeat(513));
            assertThat(event.getFormattedMessage().length()).isLessThan(1_100);
        });

        MockHttpServletRequest longPathRequest =
                new MockHttpServletRequest("GET", "/" + "p".repeat(2_000) + "\nforged");
        List<ILoggingEvent> pathEvents =
                captureWhile(() -> filter.doFilter(longPathRequest, new MockHttpServletResponse(), (req, res) -> {}));

        assertThat(pathEvents).singleElement().satisfies(event -> {
            assertThat(event.getFormattedMessage()).contains("...").doesNotContain("\n");
            assertThat(event.getFormattedMessage().length()).isLessThan(1_100);
        });
    }

    @Test
    void reportsUnhandledChainFailureAsServerErrorInsteadOfTheUnsetStatus() {
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/v1/tenants");
        MockHttpServletResponse response = new MockHttpServletResponse();

        List<ILoggingEvent> events = captureWhile(() -> filter.doFilter(request, response, (req, res) -> {
            throw new IllegalStateException("chain blew up");
        }));

        // 예외가 체인 밖으로 나가면 응답 상태가 아직 확정되지 않아 200으로 보인다.
        // 그대로 남기면 접근 로그가 성공한 요청처럼 읽힌다.
        assertThat(events).singleElement().satisfies(event -> {
            assertThat(event.getLevel()).isEqualTo(Level.ERROR);
            assertThat(event.getFormattedMessage())
                    .matches("POST /v1/tenants 500 \\(\\d+ms, unhandled\\)")
                    .doesNotContain(" 200 ");
        });
    }

    @Test
    void treatsClientDisconnectAsDebugInsteadOfUnhandledServerError() {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/v1/tenants");

        List<ILoggingEvent> events = captureWhileAtLevel(
                Level.DEBUG,
                () -> filter.doFilter(request, new MockHttpServletResponse(), (req, res) -> {
                    throw new IOException("Broken pipe");
                }));

        assertThat(events).singleElement().satisfies(event -> {
            assertThat(event.getLevel()).isEqualTo(Level.DEBUG);
            assertThat(event.getFormattedMessage())
                    .contains("client has gone away")
                    .doesNotContain("500");
            assertThat(event.getThrowableProxy()).isNull();
        });
    }

    private List<ILoggingEvent> captureWhile(ThrowingRunnable action) {
        return captureWhileAtLevel(null, action);
    }

    private List<ILoggingEvent> captureWhileAtLevel(Level level, ThrowingRunnable action) {
        Logger logger = (Logger) LoggerFactory.getLogger(RequestLoggingFilter.class);
        Level previousLevel = logger.getLevel();
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);
        if (level != null) {
            logger.setLevel(level);
        }
        try {
            action.run();
        } catch (Exception ignored) {
            // 예외 전파는 이 테스트의 관심사가 아니다. 남은 로그만 검증한다.
        } finally {
            logger.setLevel(previousLevel);
            logger.detachAppender(appender);
        }
        return appender.list;
    }

    @FunctionalInterface
    private interface ThrowingRunnable {

        void run() throws Exception;
    }

    /** 체인 실행 중(= 컨트롤러가 도는 시점)의 traceId를 꺼낸다. 필터가 끝나면 지워지기 때문이다. */
    private FilterChain capturing(String[] captured) {
        return (request, response) -> captured[0] = MDC.get("traceId");
    }

    private void assertInboundTraceIdIsReused(String inboundTraceId) throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/v1/me");
        request.addHeader(TRACE_ID_HEADER, inboundTraceId);
        MockHttpServletResponse response = new MockHttpServletResponse();
        String[] captured = new String[1];

        filter.doFilter(request, response, capturing(captured));

        assertThat(captured[0]).isEqualTo(inboundTraceId);
        assertThat(response.getHeader(TRACE_ID_HEADER)).isEqualTo(inboundTraceId);
    }

    private void assertInboundTraceIdIsRejected(String inboundTraceId) throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/v1/me");
        request.addHeader(TRACE_ID_HEADER, inboundTraceId);
        MockHttpServletResponse response = new MockHttpServletResponse();
        String[] captured = new String[1];

        filter.doFilter(request, response, capturing(captured));

        assertFullUuid(captured[0]);
        assertThat(captured[0]).isNotEqualTo(inboundTraceId);
        assertThat(response.getHeader(TRACE_ID_HEADER)).isEqualTo(captured[0]);
    }

    private void assertFullUuid(String traceId) {
        assertThat(traceId).hasSize(36);
        assertThat(UUID.fromString(traceId).toString()).isEqualTo(traceId);
    }

    private String traceIdWithMiddleCharacter(int character) {
        return "a".repeat(15) + Character.toString(character) + "b".repeat(16);
    }

    private HandlerMethod handler(String methodName, Class<?>... parameterTypes) throws NoSuchMethodException {
        return new HandlerMethod(
                new LandyApiController(), LandyApiController.class.getDeclaredMethod(methodName, parameterTypes));
    }

    private static final class LandyApiController {

        @SuppressWarnings("unused")
        private void handle(@RequestParam Long propertyId) {}

        @SuppressWarnings("unused")
        private void query(@RequestParam String propertyId, @RequestParam String scope) {}

        @SuppressWarnings("unused")
        private void queryWithMalformedValue(
                @RequestParam String propertyId, @RequestParam String scope, @RequestParam String keyword) {}

        @SuppressWarnings("unused")
        private void page(PaginationRequest pagination) {}

        @SuppressWarnings("unused")
        private void cursor(CursorPage cursorPage) {}

        @SuppressWarnings("unused")
        private void declaredValues(
                @RequestParam String keyword,
                @RequestParam String roomNumber,
                @RequestParam(name = "access_token") String accessToken,
                @RequestParam String errorCode) {}
    }

    /** web이 해석하지 않는 handler 인자 타입이다. */
    private record CursorPage(String cursor, int limit) {}
}
