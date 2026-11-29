package com.landy.apis.global.logging;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;

import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.scheduling.annotation.Async;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.LoggerContext;
import ch.qos.logback.classic.encoder.PatternLayoutEncoder;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.classic.spi.LoggingEvent;
import ch.qos.logback.core.OutputStreamAppender;
import ch.qos.logback.core.read.ListAppender;

import com.landy.web.global.logging.RequestLoggingFilter;

/**
 * 로깅 구성이 실제 스프링 컨텍스트·서블릿 체인에 붙는지 검증한다.
 * 단위 테스트는 필터와 decorator 자체만 확인하므로, 자동 등록이나 customizer 적용이 빠지면
 * 프로덕션에서 아무 효과가 없는데도 전부 통과한다. 그 간극을 막는 테스트다.
 * 필터 등록은 MockMvc(webAppContextSetup)로는 확인되지 않아 실제 컨테이너를 띄운다.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import(LoggingWiringTest.AsyncProbeConfig.class)
class LoggingWiringTest {

    @LocalServerPort
    private int port;

    @Autowired
    private AsyncProbe asyncProbe;

    @Test
    void 접근_로그_필터가_실제_필터_체인에_등록된다() throws Exception {
        var captured = captureAccessLogWhile(() -> call("/v1/me"));

        // 인증 없이 호출해 401이지만, 접근 로그는 인증 성공 여부와 무관하게 남아야 한다.
        assertThat(captured)
                .as("필터가 서블릿 체인에 등록되지 않으면 접근 로그가 하나도 남지 않는다")
                .anySatisfy(
                        message -> assertThat(message).contains("GET /v1/me").contains("401"));
    }

    @Test
    void 실제_HandlerMethod가_선언한_query만_접근_로그에_남긴다() throws Exception {
        var captured = captureAccessLogWhile(() -> call("/v1/tenants?propertyId=3&attackerPayload=do-not-log"));

        // 인증 인터셉터가 401을 반환해도 HandlerMapping은 먼저 끝났으므로 선언된 propertyId는 남는다.
        assertThat(captured)
                .anySatisfy(message -> assertThat(message)
                        .contains("GET /v1/tenants?propertyId=3")
                        .contains("401")
                        .doesNotContain("attackerPayload")
                        .doesNotContain("do-not-log"));
    }

    @Test
    void 액추에이터_경로는_접근_로그를_남기지_않는다() throws Exception {
        var captured = captureAccessLogWhile(() -> call("/actuator/health/liveness"));

        assertThat(captured).isEmpty();
    }

    @Test
    void 실제_정적_리소스는_인증을_요구하지_않는다() throws Exception {
        HttpResponse<String> response = call("/favicon.svg");

        assertThat(response.statusCode()).isEqualTo(200);
    }

    @Test
    void 없는_정적_리소스는_인증_오류가_아닌_404를_반환한다() throws Exception {
        HttpResponse<String> response = call("/favicon.ico");

        // favicon.ico 파일은 없으므로 404가 정상이다. 인증 인터셉터가 가로채면 401이 된다.
        assertThat(response.statusCode()).isEqualTo(404);
    }

    @Test
    void 루트_미매핑_요청은_공통_404와_접근_로그를_남긴다() throws Exception {
        var captured = captureAccessLogWhile(() -> {
            HttpResponse<String> response = call("/");

            assertThat(response.statusCode()).isEqualTo(404);
            assertThat(response.headers().firstValue("Content-Type"))
                    .hasValueSatisfying(value -> assertThat(value).startsWith("application/problem+json"));
            assertThat(response.body())
                    .contains("\"type\":\"/problems/not-found\"")
                    .contains("\"instance\":\"/\"")
                    .doesNotContain("access-token-missing");
        });

        assertThat(captured)
                .singleElement()
                .satisfies(message -> assertThat(message).matches("GET / 404 \\(\\d+ms\\)"));
    }

    @Test
    void 비동기_실행에_호출자의_MDC가_전달된다() throws Exception {
        MDC.put("traceId", "wiring-trace");
        MDC.put("userId", "7");
        try {
            Map<String, String> propagated = asyncProbe.capture().get(5, TimeUnit.SECONDS);

            assertThat(propagated)
                    .as("AsyncConfig의 TaskDecorator가 기본 executor에 적용되지 않으면 문맥이 비어 전달된다")
                    .containsEntry("traceId", "wiring-trace")
                    .containsEntry("userId", "7");
        } finally {
            MDC.clear();
        }
    }

    @Test
    void 콘솔_로그가_상세한_시간과_실행_문맥_형식을_사용한다() {
        LoggerContext context = (LoggerContext) LoggerFactory.getILoggerFactory();
        Logger root = context.getLogger(Logger.ROOT_LOGGER_NAME);
        PatternLayoutEncoder encoder = rootConsoleEncoder(root);
        LoggingEvent event = new LoggingEvent(
                LoggingWiringTest.class.getName(), root, Level.INFO, "console-format-probe", null, null);
        event.setMDCPropertyMap(Map.of("traceId", "wiring-trace", "userId", "7"));

        String rendered = new String(encoder.encode(event), StandardCharsets.UTF_8).replaceAll("\u001B\\[[;\\d]*m", "");

        assertThat(rendered)
                .as("로드된 encoder가 밀리초 시각과 실제 MDC 값을 로그 줄에 출력해야 한다")
                .matches("(?s)^\\d{4}-\\d{2}-\\d{2}T\\d{2}:\\d{2}:\\d{2}\\.\\d{3} INFO \\[.{15}\\] "
                        + "\\[wiring-trace/7\\] " + Pattern.quote(root.getName())
                        + "\\s*: console-format-probe\\R$");

        LoggingEvent withoutContext = new LoggingEvent(
                LoggingWiringTest.class.getName(), root, Level.INFO, "console-without-context", null, null);
        withoutContext.setMDCPropertyMap(Map.of());
        assertThat(new String(encoder.encode(withoutContext), StandardCharsets.UTF_8))
                .contains("[-/-]");
    }

    private java.util.List<String> captureAccessLogWhile(ThrowingRunnable action) throws Exception {
        Logger accessLogger = (Logger) LoggerFactory.getLogger(RequestLoggingFilter.class);
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        accessLogger.addAppender(appender);
        try {
            action.run();
        } finally {
            accessLogger.detachAppender(appender);
        }
        return appender.list.stream().map(ILoggingEvent::getFormattedMessage).toList();
    }

    private HttpResponse<String> call(String path) throws Exception {
        return HttpClient.newHttpClient()
                .send(
                        HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
                                .GET()
                                .build(),
                        HttpResponse.BodyHandlers.ofString());
    }

    private PatternLayoutEncoder rootConsoleEncoder(Logger root) {
        var appenders = root.iteratorForAppenders();
        while (appenders.hasNext()) {
            var appender = appenders.next();
            if (appender instanceof OutputStreamAppender<ILoggingEvent> streamAppender
                    && streamAppender.getEncoder() instanceof PatternLayoutEncoder encoder) {
                return encoder;
            }
        }
        throw new AssertionError("실행 로그의 console encoder가 등록되지 않았다");
    }

    @FunctionalInterface
    private interface ThrowingRunnable {

        void run() throws Exception;
    }

    @TestConfiguration
    static class AsyncProbeConfig {

        @Bean
        AsyncProbe asyncProbe() {
            return new AsyncProbe();
        }
    }

    static class AsyncProbe {

        @Async
        public CompletableFuture<Map<String, String>> capture() {
            return CompletableFuture.completedFuture(MDC.getCopyOfContextMap());
        }
    }
}
