package com.landy.web.global.exception;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.lang.reflect.Method;
import java.net.URI;
import java.util.List;
import java.util.Set;

import jakarta.validation.ConstraintViolationException;
import jakarta.validation.Valid;

import org.junit.jupiter.api.Test;
import org.springframework.context.support.DefaultMessageSourceResolvable;
import org.springframework.core.MethodParameter;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.mock.http.MockHttpInputMessage;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.validation.BeanPropertyBindingResult;
import org.springframework.validation.FieldError;
import org.springframework.validation.method.MethodValidationResult;
import org.springframework.validation.method.ParameterValidationResult;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.MissingPathVariableException;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.method.annotation.HandlerMethodValidationException;

import com.landy.usecases.global.exception.BusinessException;
import com.landy.usecases.global.exception.ErrorCode;

class GlobalExceptionHandlerTest {

    private final GlobalExceptionHandler handler = new GlobalExceptionHandler(false);

    @Test
    void missingQueryParamReturnsQueryParamInvalid() {
        MissingServletRequestParameterException exception =
                new MissingServletRequestParameterException("tenantId", "Long");

        ProblemDetail problem = handler.handleMissingServletRequestParameterException(exception);

        assertProblem(problem, ErrorCode.QUERY_PARAM_INVALID);
    }

    @Test
    void requestParamTypeMismatchFromMvcReturnsQueryParamInvalid() throws Exception {
        MockMvc mockMvc = MockMvcBuilders.standaloneSetup(new SampleController())
                .setControllerAdvice(handler)
                .build();

        mockMvc.perform(get("/samples").param("tenantId", "{tenantId}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.type").value("/problems/query-param-invalid"))
                .andExpect(jsonPath("$.detail").value(ErrorCode.QUERY_PARAM_INVALID.getMessage()));
    }

    @Test
    void pathVariableTypeMismatchFromMvcReturnsPathVariableInvalid() throws Exception {
        MockMvc mockMvc = MockMvcBuilders.standaloneSetup(new SampleController())
                .setControllerAdvice(handler)
                .build();

        mockMvc.perform(get("/samples/{tenantId}", "{tenantId}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.type").value("/problems/path-variable-invalid"))
                .andExpect(jsonPath("$.detail").value(ErrorCode.PATH_VARIABLE_INVALID.getMessage()));
    }

    @Test
    void unsupportedRequestContentTypeReturns415InsteadOfInternalError() throws Exception {
        MockMvc mockMvc = MockMvcBuilders.standaloneSetup(new SampleController())
                .setControllerAdvice(handler)
                .build();

        mockMvc.perform(post("/samples").contentType(MediaType.TEXT_PLAIN).content("tenantId=1"))
                .andExpect(status().isUnsupportedMediaType())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.type").value("/problems/unsupported-media-type"))
                .andExpect(jsonPath("$.title").value("Unsupported Media Type"))
                .andExpect(jsonPath("$.detail").value(ErrorCode.UNSUPPORTED_MEDIA_TYPE.getMessage()));
    }

    @Test
    void unacceptableResponseTypeReturns406ProblemInsteadOfInternalError() throws Exception {
        MockMvc mockMvc = MockMvcBuilders.standaloneSetup(new SampleController())
                .setControllerAdvice(handler)
                .build();

        mockMvc.perform(get("/samples").param("tenantId", "1").accept(MediaType.TEXT_PLAIN))
                .andExpect(status().isNotAcceptable())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.type").value("/problems/not-acceptable"))
                .andExpect(jsonPath("$.title").value("Not Acceptable"))
                .andExpect(jsonPath("$.detail").value(ErrorCode.NOT_ACCEPTABLE.getMessage()));
    }

    @Test
    void blankPathVariableReturnsPathVariableInvalidInsteadOfInternalError() throws Exception {
        MockMvc mockMvc = MockMvcBuilders.standaloneSetup(new SampleController())
                .setControllerAdvice(handler)
                .build();

        // 공백만 있는 경로 세그먼트는 Long으로 변환하면 null이 되어 MissingPathVariableException이 된다.
        mockMvc.perform(get("/samples/{tenantId}", " "))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.type").value("/problems/path-variable-invalid"))
                .andExpect(jsonPath("$.detail").value(ErrorCode.PATH_VARIABLE_INVALID.getMessage()));
    }

    @Test
    void pathTemplateMismatchStaysAnInternalError() throws NoSuchMethodException {
        // handler 선언과 경로 템플릿이 맞지 않는 서버 설정 오류는 클라이언트 오류로 바꾸지 않는다.
        ProblemDetail problem = handler.handleMissingPathVariableException(
                new MissingPathVariableException("tenantId", pathVariableParameter()));

        assertProblemShape(problem, ErrorCode.INTERNAL_ERROR, 500, "Internal Server Error");
    }

    @Test
    void requestParamValidationReturnsQueryParamInvalid() throws NoSuchMethodException {
        HandlerMethodValidationException exception = methodValidationException(queryParamParameter());

        ProblemDetail problem = handler.handleHandlerMethodValidationException(exception);

        assertProblem(problem, ErrorCode.QUERY_PARAM_INVALID);
    }

    @Test
    void pathVariableValidationReturnsPathVariableInvalid() throws NoSuchMethodException {
        HandlerMethodValidationException exception = methodValidationException(pathVariableParameter());

        ProblemDetail problem = handler.handleHandlerMethodValidationException(exception);

        assertPathVariableInvalid(problem);
    }

    @Test
    void constraintViolationFallsBackToInvalidRequest() {
        ConstraintViolationException exception = new ConstraintViolationException("validation failed", Set.of());

        ProblemDetail problem = handler.handleConstraintViolationException(exception);

        assertInvalidRequest(problem);
    }

    @Test
    void invalidRequestBodyFieldReturnsRequestBodyInvalidProblemDetail() throws NoSuchMethodException {
        MethodArgumentNotValidException exception = validationException("tenantId", "NotNull");

        ProblemDetail problem = handler.handleMethodArgumentNotValidException(exception);

        assertProblem(problem, ErrorCode.REQUEST_BODY_INVALID);
    }

    @Test
    void invalidRequestBodyReturnsRfc9457ProblemDetail() {
        HttpMessageNotReadableException exception = new HttpMessageNotReadableException(
                "Required request body is missing", new MockHttpInputMessage(new byte[0]));

        ProblemDetail problem = handler.handleHttpMessageNotReadableException(exception);

        assertProblem(problem, ErrorCode.REQUEST_BODY_INVALID);
    }

    @Test
    void businessExceptionPreservesOccurrenceDetail() {
        BusinessException exception =
                BusinessException.of(ErrorCode.OAUTH_AUTHENTICATION_FAILED, "Google id token 검증에 실패했습니다");

        ProblemDetail problem = handler.handleBusinessException(exception);

        assertProblemShape(problem, ErrorCode.OAUTH_AUTHENTICATION_FAILED, 401, "Unauthorized");
        assertThat(problem.getDetail()).isEqualTo("Google id token 검증에 실패했습니다");
    }

    private HandlerMethodValidationException methodValidationException(MethodParameter parameter) {
        Method method = parameter.getMethod();
        ParameterValidationResult parameterResult = new ParameterValidationResult(
                parameter,
                null,
                List.of(new DefaultMessageSourceResolvable("validation failed")),
                null,
                null,
                null,
                (resolvable, targetType) -> null);
        MethodValidationResult validationResult = MethodValidationResult.create(this, method, List.of(parameterResult));
        return new HandlerMethodValidationException(validationResult);
    }

    private MethodArgumentNotValidException validationException(String field, String validationCode)
            throws NoSuchMethodException {
        BeanPropertyBindingResult bindingResult = new BeanPropertyBindingResult(new SampleRequest(null), "request");
        bindingResult.addError(new FieldError(
                "request", field, null, false, new String[] {validationCode}, null, "validation failed"));
        return new MethodArgumentNotValidException(requestBodyParameter(), bindingResult);
    }

    private MethodParameter requestBodyParameter() throws NoSuchMethodException {
        return new MethodParameter(
                GlobalExceptionHandlerTest.class.getDeclaredMethod("sampleRequestBody", SampleRequest.class), 0);
    }

    private MethodParameter queryParamParameter() throws NoSuchMethodException {
        return new MethodParameter(
                GlobalExceptionHandlerTest.class.getDeclaredMethod("sampleQueryParam", Long.class), 0);
    }

    private MethodParameter pathVariableParameter() throws NoSuchMethodException {
        return new MethodParameter(
                GlobalExceptionHandlerTest.class.getDeclaredMethod("samplePathVariable", Long.class), 0);
    }

    @SuppressWarnings("unused")
    private void sampleRequestBody(@Valid @RequestBody SampleRequest request) {}

    @SuppressWarnings("unused")
    private void sampleQueryParam(@RequestParam Long tenantId) {}

    @SuppressWarnings("unused")
    private void samplePathVariable(@PathVariable Long tenantId) {}

    private void assertProblem(ProblemDetail problem, ErrorCode errorCode) {
        assertProblemShape(problem, errorCode, 400, "Bad Request");
        assertThat(problem.getDetail()).isEqualTo(errorCode.getMessage());
    }

    private void assertProblemShape(ProblemDetail problem, ErrorCode errorCode, int status, String title) {
        assertThat(problem.getType()).isEqualTo(URI.create(problemType(errorCode)));
        assertThat(problem.getTitle()).isEqualTo(title);
        assertThat(problem.getStatus()).isEqualTo(status);
        assertThat(problem.getProperties()).isNullOrEmpty();
    }

    private void assertInvalidRequest(ProblemDetail problem) {
        assertProblem(problem, ErrorCode.INVALID_REQUEST);
    }

    private void assertPathVariableInvalid(ProblemDetail problem) {
        assertProblem(problem, ErrorCode.PATH_VARIABLE_INVALID);
    }

    private String problemType(ErrorCode errorCode) {
        return "/problems/" + errorCode.name().toLowerCase().replace('_', '-');
    }

    private record SampleRequest(Long tenantId) {}

    @RestController
    private static class SampleController {

        @GetMapping("/samples")
        Long sample(@RequestParam Long tenantId) {
            return tenantId;
        }

        @GetMapping("/samples/{tenantId}")
        Long samplePath(@PathVariable Long tenantId) {
            return tenantId;
        }

        @PostMapping("/samples")
        Long create(@RequestBody SampleRequest request) {
            return request.tenantId();
        }
    }
}
