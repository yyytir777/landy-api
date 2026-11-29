package com.landy.admin.global.exception;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.io.IOException;
import java.util.List;

import jakarta.validation.Valid;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.core.MethodParameter;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.validation.BeanPropertyBindingResult;
import org.springframework.validation.FieldError;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.servlet.resource.NoResourceFoundException;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;

import com.landy.admin.global.config.AdminStandalone;

/**
 * 관리자 요청 오류 처리의 로그 정책과 단독 실행 fallback을 고정한다. 사용자 API 공용 처리기와 태그·레벨·문구·logger 이름이 같고,
 * 사용자가 보낸 값은 남기지 않으며, 이미 연결을 끊은 클라이언트는 서버 실패로 분류하지 않는다.
 */
class AdminRequestExceptionHandlingTest {

    private final AdminFallbackExceptionHandler handler = new AdminFallbackExceptionHandler(false);
    private final ListAppender<ILoggingEvent> appender = new ListAppender<>();
    private Logger logger;

    @BeforeEach
    void attachAppender() {
        logger = (Logger) LoggerFactory.getLogger(AdminRequestExceptionHandling.REQUEST_ERROR_LOGGER);
        logger.setLevel(Level.DEBUG);
        appender.start();
        logger.addAppender(appender);
    }

    @AfterEach
    void detachAppender() {
        logger.detachAppender(appender);
        appender.stop();
    }

    @Test
    void bodyValidationLogKeepsFieldNamesButNotSubmittedValues() throws NoSuchMethodException {
        BeanPropertyBindingResult bindingResult = new BeanPropertyBindingResult(new Object(), "request");
        bindingResult.addError(new FieldError(
                "request", "phoneNumber", "010-1234-5678", false, new String[] {"Pattern"}, null, "형식 오류"));
        MethodParameter parameter = new MethodParameter(
                AdminRequestExceptionHandlingTest.class.getDeclaredMethod("sampleBody", String.class), 0);

        ProblemDetail problem = handler.handleMethodArgumentNotValidException(
                new MethodArgumentNotValidException(parameter, bindingResult));

        assertThat(problem.getType()).hasToString("/problems/request-body-invalid");
        assertThat(messages()).containsExactly("[MethodArgumentNotValid] : fields=[phoneNumber:Pattern]");
        assertThat(levels()).containsExactly(Level.INFO);
    }

    @Test
    void noResourceUsesTheAccessLogWithoutAnExceptionLog() {
        ProblemDetail problem =
                handler.handleNoResourceFoundException(new NoResourceFoundException(HttpMethod.GET, "/", ""));

        assertThat(problem.getStatus()).isEqualTo(404);
        assertThat(problem.getDetail()).isEqualTo("요청한 리소스를 찾을 수 없습니다");
        assertThat(appender.list).isEmpty();
    }

    @Test
    void clientDisconnectsAreLoggedAtDebugWithoutCreatingAResponse() {
        ProblemDetail response = handler.handleException(new IOException("Broken pipe"));

        assertThat(response).isNull();
        assertThat(appender.list).singleElement().satisfies(event -> {
            assertThat(event.getLevel()).isEqualTo(Level.DEBUG);
            assertThat(event.getFormattedMessage()).contains("client has gone away");
            assertThat(event.getThrowableProxy()).isNull();
        });
    }

    @Test
    void unexpectedExceptionsStayAtErrorAndReturnInternalServerError() {
        ProblemDetail response = handler.handleException(new IllegalStateException("failure"));

        assertThat(response.getStatus()).isEqualTo(500);
        assertThat(response.getType()).hasToString("/problems/internal-error");
        assertThat(appender.list).singleElement().satisfies(event -> {
            assertThat(event.getLevel()).isEqualTo(Level.ERROR);
            assertThat(event.getFormattedMessage()).isEqualTo("[Exception] Unhandled exception");
            assertThat(event.getThrowableProxy()).isNotNull();
        });
    }

    @Test
    void fallbackRendersHandlerlessMethodErrorsLikeTheUserApi() throws Exception {
        MockMvc mvc = MockMvcBuilders.standaloneSetup(new FrameworkController())
                .setControllerAdvice(handler)
                .build();

        mvc.perform(put("/probe"))
                .andExpect(status().isMethodNotAllowed())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.type").value("/problems/method-not-allowed"))
                .andExpect(jsonPath("$.title").value("Method Not Allowed"))
                .andExpect(jsonPath("$.detail").value("지원하지 않는 HTTP 메서드입니다"))
                .andExpect(jsonPath("$.instance").value("/probe"));
        assertThat(messages()).containsExactly("[MethodNotSupported] : method=PUT");
        mvc.perform(get("/probe/unhandled"))
                .andExpect(status().isInternalServerError())
                .andExpect(jsonPath("$.type").value("/problems/internal-error"));
    }

    @Test
    void fallbackIsOnlyForTheStandaloneRuntimeAndRunsAfterEveryOtherAdvice() {
        ConditionalOnProperty condition =
                AdminFallbackExceptionHandler.class.getAnnotation(ConditionalOnProperty.class);
        assertThat(condition.name()).containsExactly(AdminStandalone.PROPERTY);
        assertThat(condition.havingValue()).isEqualTo("true");
        assertThat(AdminFallbackExceptionHandler.class
                        .getAnnotation(Order.class)
                        .value())
                .isEqualTo(Ordered.LOWEST_PRECEDENCE);
        RestControllerAdvice advice = AdminFallbackExceptionHandler.class.getAnnotation(RestControllerAdvice.class);
        assertThat(advice.basePackages()).isEmpty();
        assertThat(advice.assignableTypes()).isEmpty();
    }

    private List<String> messages() {
        return appender.list.stream().map(ILoggingEvent::getFormattedMessage).toList();
    }

    private List<Level> levels() {
        return appender.list.stream().map(ILoggingEvent::getLevel).toList();
    }

    @SuppressWarnings("unused")
    private void sampleBody(@Valid @RequestBody String body) {}

    /** 관리자 컨트롤러 패키지 밖의 handler다. 단독 실행의 프레임워크·문서 handler를 흉내 낸다. */
    @RestController
    private static class FrameworkController {

        @GetMapping("/probe")
        String probe() {
            return "ok";
        }

        @GetMapping("/probe/unhandled")
        String unhandled() {
            throw new IllegalStateException("unexpected");
        }
    }
}
