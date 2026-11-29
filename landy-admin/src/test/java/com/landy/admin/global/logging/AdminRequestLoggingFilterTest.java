package com.landy.admin.global.logging;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;

import jakarta.servlet.FilterChain;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.data.domain.Pageable;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.HandlerMapping;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;

import com.landy.admin.presentation.AdminTenantController;
import com.landy.admin.presentation.AdminUserController;

/** 관리자 접근 로그가 사용자 API 접근 로그와 같은 줄·실행 문맥을 남기고, 실행 형태에 맞는 경로만 맡는지 고정한다. */
class AdminRequestLoggingFilterTest {

    private static final String TRACE_ID_HEADER = "X-Request-Id";

    private final AdminRequestLoggingFilter integrated = new AdminRequestLoggingFilter(false);
    private final AdminRequestLoggingFilter standalone = new AdminRequestLoggingFilter(true);

    @ParameterizedTest
    @ValueSource(
            strings = {
                "/v1/admin/users",
                "/v1/admin",
                "/internal/v1/contract-ocr/tasks/1/claim",
                "/v1/admin;x/users",
                "/internal/v1/contract%2Docr/tasks/1/claim"
            })
    void integratedRuntimeLogsOnlyAdminOwnedPathsWithTheParsedPath(String path) {
        assertThat(integrated.shouldNotFilter(new MockHttpServletRequest("GET", path)))
                .isFalse();
    }

    @ParameterizedTest
    @ValueSource(strings = {"/v1/me", "/v1/tenants", "/v1/administrators", "/", "/error", "/internal/v1/other"})
    void integratedRuntimeLeavesEveryOtherPathToTheUserApiAccessLog(String path) {
        assertThat(integrated.shouldNotFilter(new MockHttpServletRequest("GET", path)))
                .isTrue();
    }

    @ParameterizedTest
    @ValueSource(strings = {"/v1/admin/users", "/v1/me", "/", "/wp-login.php"})
    void standaloneRuntimeLogsEveryPath(String path) {
        assertThat(standalone.shouldNotFilter(new MockHttpServletRequest("GET", path)))
                .isFalse();
    }

    @Test
    void bothRuntimesSkipHealthCheckMetricsDocumentsAndPreflight() {
        for (AdminRequestLoggingFilter filter : List.of(integrated, standalone)) {
            assertThat(filter.shouldNotFilter(new MockHttpServletRequest("GET", "/actuator/health/liveness")))
                    .isTrue();
            assertThat(filter.shouldNotFilter(new MockHttpServletRequest("GET", "/actuator/prometheus")))
                    .isTrue();
            assertThat(filter.shouldNotFilter(new MockHttpServletRequest("GET", "/v3/api-docs")))
                    .isTrue();
            assertThat(filter.shouldNotFilter(new MockHttpServletRequest("GET", "/scalar")))
                    .isTrue();
            assertThat(filter.shouldNotFilter(new MockHttpServletRequest("GET", "/favicon.ico")))
                    .isTrue();
            assertThat(filter.shouldNotFilter(new MockHttpServletRequest("OPTIONS", "/v1/admin/users")))
                    .isTrue();
        }
    }

    @Test
    void generatesAndReturnsFullUuidWhenInboundTraceIdIsAbsent() throws Exception {
        String[] captured = new String[1];
        MockHttpServletResponse response = new MockHttpServletResponse();

        integrated.doFilter(new MockHttpServletRequest("GET", "/v1/admin/users"), response, capturing(captured));

        assertFullUuid(captured[0]);
        assertThat(response.getHeader(TRACE_ID_HEADER)).isEqualTo(captured[0]);
    }

    @Test
    void reusesOnlyExactNginxRequestIds() throws Exception {
        assertInboundTraceIdIsReused("0123456789abcdef0123456789abcdef");
        assertInboundTraceIdIsReused("0".repeat(32));
        assertInboundTraceIdIsReused("f".repeat(32));
        assertInboundTraceIdIsRejected("a".repeat(31));
        assertInboundTraceIdIsRejected("a".repeat(33));
        assertInboundTraceIdIsRejected("F".repeat(32));
        assertInboundTraceIdIsRejected("0".repeat(31) + "g");
        assertInboundTraceIdIsRejected("a".repeat(15) + "\n" + "b".repeat(16));
        assertInboundTraceIdIsRejected("-");
        assertInboundTraceIdIsRejected("");
    }

    @Test
    void clearsContextSoItDoesNotLeakToTheNextRequestOnTheSameThread() throws Exception {
        integrated.doFilter(
                new MockHttpServletRequest("GET", "/v1/admin/users"),
                new MockHttpServletResponse(),
                (req, res) -> MDC.put("userId", "42"));

        assertThat(MDC.get("traceId")).isNull();
        assertThat(MDC.get("userId")).isNull();
    }

    @Test
    void logsMethodTargetStatusAndDurationAsOneInfoLine() {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/v1/admin/maintenance-requests");
        request.setQueryString("status=SUBMITTED&page=2&attackerPayload=do-not-log");
        request.setAttribute(HandlerMapping.BEST_MATCHING_HANDLER_ATTRIBUTE, handler("list", String.class, int.class));
        MockHttpServletResponse response = new MockHttpServletResponse();
        response.setStatus(403);

        List<ILoggingEvent> events = captureWhile(() -> integrated.doFilter(request, response, (req, res) -> {}));

        assertThat(events).singleElement().satisfies(event -> {
            assertThat(event.getLevel()).isEqualTo(Level.INFO);
            assertThat(event.getLoggerName()).isEqualTo(AdminRequestLoggingFilter.class.getName());
            assertThat(event.getFormattedMessage())
                    .matches("GET /v1/admin/maintenance-requests\\?status=SUBMITTED&page=2 403 \\(\\d+ms\\)");
        });
    }

    @Test
    void logsPagingQueryOfAdminPageableHandlers() {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/v1/admin/notifications");
        request.setQueryString("page=2&size=20&sort=createdAt%2Cdesc&cursor=secret");
        request.setAttribute(HandlerMapping.BEST_MATCHING_HANDLER_ATTRIBUTE, handler("page", Pageable.class));

        List<ILoggingEvent> events =
                captureWhile(() -> integrated.doFilter(request, new MockHttpServletResponse(), (req, res) -> {}));

        assertThat(events)
                .singleElement()
                .satisfies(event -> assertThat(event.getFormattedMessage())
                        .contains("/v1/admin/notifications?page=2&size=20&sort=createdAt%2Cdesc ")
                        .doesNotContain("cursor"));
    }

    @Test
    void redactsDeclaredSearchAndContactValuesIncludingDuplicatesAndEncodedNamesButRetainsDiagnosticValues() {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/v1/admin/search-probe");
        request.setQueryString("keyword=landlord%40example.com&%6beyword=010-1234-5678"
                + "&email=private%40example.com&ph%6fne=01099998888"
                + "&userId=42&from=2026-10-05&page=2&size=20&sort=userId%2Cdesc"
                + "&unrelated=hidden%40example.com&keyword=%invalid");
        request.setAttribute(
                HandlerMapping.BEST_MATCHING_HANDLER_ATTRIBUTE,
                handler("search", String.class, String.class, String.class, Long.class, String.class, Pageable.class));

        List<ILoggingEvent> events =
                captureWhile(() -> integrated.doFilter(request, new MockHttpServletResponse(), (req, res) -> {}));

        assertThat(events)
                .singleElement()
                .satisfies(event -> assertThat(event.getFormattedMessage())
                        .contains("keyword=[REDACTED]&keyword=[REDACTED]&email=[REDACTED]&phone=[REDACTED]")
                        .contains("userId=42&from=2026-10-05&page=2&size=20&sort=userId%2Cdesc")
                        .doesNotContain(
                                "landlord", "private", "010-1234", "0109999", "hidden", "unrelated", "%invalid"));
    }

    @Test
    void actualUserAndTenantSearchHandlersRedactKeywordsEvenWhenTheFinalResponseIsBadRequest() {
        List<HandlerMethod> handlers = List.of(
                searchHandler(new AdminUserController(null, null), "getUsers"),
                searchHandler(new AdminTenantController(null), "getTenants"));
        List<ILoggingEvent> events = captureWhile(() -> {
            for (HandlerMethod mapped : handlers) {
                MockHttpServletRequest request = new MockHttpServletRequest("GET", "/v1/admin/search");
                request.setQueryString(
                        "keyword=private%40example.com&%6beyword=01012345678&userId=42&page=1&size=20&unknown=secret");
                request.setAttribute(HandlerMapping.BEST_MATCHING_HANDLER_ATTRIBUTE, mapped);
                MockHttpServletResponse response = new MockHttpServletResponse();
                integrated.doFilter(request, response, (req, res) -> response.setStatus(400));
            }
        });

        assertThat(events).hasSize(2).allSatisfy(event -> {
            assertThat(event.getLevel()).isEqualTo(Level.INFO);
            assertThat(event.getFormattedMessage())
                    .contains("keyword=[REDACTED]&keyword=[REDACTED]&userId=42&page=1&size=20 400 ")
                    .doesNotContain("private", "01012345678", "unknown", "secret");
        });
    }

    @Test
    void omitsQueryStringWhenNoLandyHandlerWasMapped() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/wp-login.php");
        request.setQueryString("redirect=https://attacker.example");
        MockHttpServletRequest frameworkRequest = new MockHttpServletRequest("GET", "/error");
        frameworkRequest.setQueryString("detail=not-for-logging");
        frameworkRequest.setAttribute(
                HandlerMapping.BEST_MATCHING_HANDLER_ATTRIBUTE,
                new HandlerMethod(new Object(), Object.class.getDeclaredMethod("toString")));

        List<ILoggingEvent> events = captureWhile(() -> {
            standalone.doFilter(request, new MockHttpServletResponse(), (req, res) -> {});
            standalone.doFilter(frameworkRequest, new MockHttpServletResponse(), (req, res) -> {});
        });

        assertThat(events)
                .extracting(ILoggingEvent::getFormattedMessage)
                .satisfiesExactly(
                        first ->
                                assertThat(first).contains("GET /wp-login.php ").doesNotContain("redirect="),
                        second -> assertThat(second).contains("GET /error ").doesNotContain("detail="));
    }

    @Test
    void safelyEncodesControlCharactersAndCapsLength() {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/v1/admin/maintenance-requests");
        request.setQueryString("status=first\nforged&page=%invalid");
        request.setAttribute(HandlerMapping.BEST_MATCHING_HANDLER_ATTRIBUTE, handler("list", String.class, int.class));
        MockHttpServletRequest longPath = new MockHttpServletRequest("GET", "/v1/admin/" + "p".repeat(2_000) + "\nx");

        List<ILoggingEvent> events = captureWhile(() -> {
            integrated.doFilter(request, new MockHttpServletResponse(), (req, res) -> {});
            integrated.doFilter(longPath, new MockHttpServletResponse(), (req, res) -> {});
        });

        assertThat(events)
                .extracting(ILoggingEvent::getFormattedMessage)
                .satisfiesExactly(
                        first -> assertThat(first)
                                .contains("status=first%0Aforged")
                                .doesNotContain("\n")
                                .doesNotContain("page="),
                        second -> {
                            assertThat(second).contains("...").doesNotContain("\n");
                            assertThat(second.length()).isLessThan(1_100);
                        });
    }

    @Test
    void reportsUnhandledChainFailureAsServerErrorAndKeepsTheTraceIdHeader() {
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/v1/admin/notifications/dispatch");
        MockHttpServletResponse response = new MockHttpServletResponse();
        String[] captured = new String[1];

        List<ILoggingEvent> events =
                captureWhile(() -> assertThatThrownBy(() -> integrated.doFilter(request, response, (req, res) -> {
                            captured[0] = MDC.get("traceId");
                            throw new IllegalStateException("chain blew up");
                        }))
                        .isInstanceOf(IllegalStateException.class));

        assertThat(response.getHeader(TRACE_ID_HEADER)).isEqualTo(captured[0]);
        assertThat(MDC.get("traceId")).isNull();
        assertThat(events).singleElement().satisfies(event -> {
            assertThat(event.getLevel()).isEqualTo(Level.ERROR);
            assertThat(event.getFormattedMessage())
                    .matches("POST /v1/admin/notifications/dispatch 500 \\(\\d+ms, unhandled\\)");
        });
    }

    @Test
    void treatsClientDisconnectAsDebugInsteadOfUnhandledServerError() {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/v1/admin/users");

        List<ILoggingEvent> events = captureWhileAtLevel(
                Level.DEBUG,
                () -> integrated.doFilter(request, new MockHttpServletResponse(), (req, res) -> {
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
        Logger logger = (Logger) LoggerFactory.getLogger(AdminRequestLoggingFilter.ACCESS_LOG_LOGGER);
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
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/v1/admin/users");
        request.addHeader(TRACE_ID_HEADER, inboundTraceId);
        MockHttpServletResponse response = new MockHttpServletResponse();
        String[] captured = new String[1];

        integrated.doFilter(request, response, capturing(captured));

        assertThat(captured[0]).isEqualTo(inboundTraceId);
        assertThat(response.getHeader(TRACE_ID_HEADER)).isEqualTo(inboundTraceId);
    }

    private void assertInboundTraceIdIsRejected(String inboundTraceId) throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/v1/admin/users");
        request.addHeader(TRACE_ID_HEADER, inboundTraceId);
        MockHttpServletResponse response = new MockHttpServletResponse();
        String[] captured = new String[1];

        integrated.doFilter(request, response, capturing(captured));

        assertFullUuid(captured[0]);
        assertThat(captured[0]).isNotEqualTo(inboundTraceId);
        assertThat(response.getHeader(TRACE_ID_HEADER)).isEqualTo(captured[0]);
    }

    private void assertFullUuid(String traceId) {
        assertThat(traceId).hasSize(36);
        assertThat(UUID.fromString(traceId).toString()).isEqualTo(traceId);
    }

    private HandlerMethod handler(String methodName, Class<?>... parameterTypes) {
        try {
            return new HandlerMethod(
                    new AdminProbeController(),
                    AdminProbeController.class.getDeclaredMethod(methodName, parameterTypes));
        } catch (NoSuchMethodException e) {
            throw new IllegalStateException(e);
        }
    }

    private HandlerMethod searchHandler(Object controller, String methodName) {
        return new HandlerMethod(
                controller,
                Arrays.stream(controller.getClass().getDeclaredMethods())
                        .filter(method -> method.getName().equals(methodName))
                        .findFirst()
                        .orElseThrow());
    }

    private static final class AdminProbeController {

        @SuppressWarnings("unused")
        private void list(@RequestParam String status, @RequestParam(name = "page") int page) {}

        @SuppressWarnings("unused")
        private void page(Pageable pageable) {}

        @SuppressWarnings("unused")
        private void search(
                @RequestParam String keyword,
                @RequestParam String email,
                @RequestParam String phone,
                @RequestParam Long userId,
                @RequestParam String from,
                Pageable pageable) {}
    }
}
