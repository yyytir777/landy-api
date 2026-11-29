package com.landy.web.global.exception;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.util.List;

import jakarta.validation.Valid;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.core.MethodParameter;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.validation.BeanPropertyBindingResult;
import org.springframework.validation.FieldError;
import org.springframework.web.HttpMediaTypeNotAcceptableException;
import org.springframework.web.HttpMediaTypeNotSupportedException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.servlet.resource.NoResourceFoundException;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;

import com.landy.usecases.global.exception.BusinessException;
import com.landy.usecases.global.exception.ErrorCode;

/**
 * 예외 로그의 세 가지 정책을 고정한다.
 * - 사용자가 보낸 값은 로그에 남기지 않는다(PII).
 * - 레벨은 조치 주체로 정한다. 클라이언트 잘못(4xx)은 info, 서버·외부 연동 실패(5xx)는 error.
 * - 이미 연결을 끊은 클라이언트는 일반 서버 실패로 분류하지 않는다.
 */
class GlobalExceptionHandlerLoggingTest {

    private final GlobalExceptionHandler handler = new GlobalExceptionHandler(false);
    private final ListAppender<ILoggingEvent> appender = new ListAppender<>();
    private Logger logger;

    @BeforeEach
    void attachAppender() {
        logger = (Logger) LoggerFactory.getLogger(GlobalExceptionHandler.class);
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
        MethodArgumentNotValidException exception = validationExceptionRejecting("phoneNumber", "010-1234-5678");

        handler.handleMethodArgumentNotValidException(exception);

        assertThat(loggedMessages()).anySatisfy(message -> assertThat(message).contains("phoneNumber"));
        assertThat(loggedMessages()).noneSatisfy(message -> assertThat(message).contains("010-1234-5678"));
    }

    @Test
    void clientErrorsAreLoggedAtInfoSoWarnStaysMeaningful() {
        handler.handleBusinessException(BusinessException.of(ErrorCode.ACCESS_TOKEN_EXPIRED));

        assertThat(loggedLevels()).containsExactly(Level.INFO);
    }

    @Test
    void unsupportedAndUnacceptableMediaTypesAreClientErrorsLoggedAtInfo() {
        ProblemDetail unsupported = handler.handleHttpMediaTypeNotSupportedException(
                new HttpMediaTypeNotSupportedException(MediaType.TEXT_PLAIN, List.of(MediaType.APPLICATION_JSON)));
        ProblemDetail unacceptable = handler.handleHttpMediaTypeNotAcceptableException(
                new HttpMediaTypeNotAcceptableException(List.of(MediaType.APPLICATION_JSON)));

        assertThat(unsupported.getStatus()).isEqualTo(415);
        assertThat(unacceptable.getStatus()).isEqualTo(406);
        assertThat(loggedLevels()).containsExactly(Level.INFO, Level.INFO);
        assertThat(appender.list)
                .allSatisfy(event -> assertThat(event.getThrowableProxy()).isNull());
    }

    @Test
    void noResourceUsesAccessLogWithoutDuplicatingAnIncompleteExceptionLog() {
        NoResourceFoundException exception = new NoResourceFoundException(HttpMethod.GET, "/", "");

        ProblemDetail response = handler.handleNoResourceFoundException(exception);

        assertThat(response.getStatus()).isEqualTo(404);
        assertThat(appender.list).isEmpty();
    }

    @Test
    void serverErrorsAreLoggedAtErrorEvenWhenWrappedInBusinessException() {
        handler.handleBusinessException(BusinessException.of(ErrorCode.FCM_FAILED));

        assertThat(loggedLevels()).containsExactly(Level.ERROR);
    }

    @Test
    void clientDisconnectsAreLoggedAtDebugWithoutCreatingServerErrorResponse() {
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
        assertThat(appender.list).singleElement().satisfies(event -> {
            assertThat(event.getLevel()).isEqualTo(Level.ERROR);
            assertThat(event.getThrowableProxy()).isNotNull();
        });
    }

    private List<String> loggedMessages() {
        return appender.list.stream().map(ILoggingEvent::getFormattedMessage).toList();
    }

    private List<Level> loggedLevels() {
        return appender.list.stream().map(ILoggingEvent::getLevel).toList();
    }

    private MethodArgumentNotValidException validationExceptionRejecting(String field, String rejectedValue)
            throws NoSuchMethodException {
        BeanPropertyBindingResult bindingResult = new BeanPropertyBindingResult(new Object(), "request");
        bindingResult.addError(new FieldError(
                "request", field, rejectedValue, false, new String[] {"Pattern"}, null, "형식이 올바르지 않습니다"));
        MethodParameter parameter = new MethodParameter(
                GlobalExceptionHandlerLoggingTest.class.getDeclaredMethod("sampleBody", String.class), 0);
        return new MethodArgumentNotValidException(parameter, bindingResult);
    }

    @SuppressWarnings("unused")
    private void sampleBody(@Valid @RequestBody String body) {}
}
