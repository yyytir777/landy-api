package com.landy.web.global.exception;

import static com.landy.web.global.exception.ErrorCodeHttpMapper.toProblemDetail;

import java.util.stream.Collectors;

import jakarta.validation.ConstraintViolation;
import jakarta.validation.ConstraintViolationException;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.MethodParameter;
import org.springframework.dao.ConcurrencyFailureException;
import org.springframework.http.ProblemDetail;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.validation.BindingResult;
import org.springframework.validation.FieldError;
import org.springframework.validation.method.ParameterValidationResult;
import org.springframework.web.HttpMediaTypeNotAcceptableException;
import org.springframework.web.HttpMediaTypeNotSupportedException;
import org.springframework.web.HttpRequestMethodNotSupportedException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.MissingPathVariableException;
import org.springframework.web.bind.MissingRequestHeaderException;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.HandlerMethodValidationException;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.servlet.resource.NoResourceFoundException;
import org.springframework.web.util.DisconnectedClientHelper;

import lombok.extern.slf4j.Slf4j;

import com.landy.usecases.global.exception.BusinessException;
import com.landy.usecases.global.exception.ErrorCode;

/**
 * 모든 예외를 RFC 9457 ProblemDetail로 변환하고, 접근 로그만으로 알 수 없는 원인을 별도 로그로 남긴다.
 *
 * <p>로그 레벨 정책: 요청 자체의 성공·실패는 접근 로그(RequestLoggingFilter)가 상태 코드로 이미 남긴다.
 * 따라서 여기서는 "누가 조치해야 하는가"로 레벨을 정한다. 클라이언트가 잘못 보낸 4xx는 서버가 조치할 것이
 * 없으므로 info, 미매핑 경로 404는 접근 로그만 남긴다. 서버·외부 연동 문제인 5xx만 error로 올리고 Sentry에 보낸다.
 * 4xx까지 warn으로 남기면 access 토큰 만료(수명 30분)처럼 정상 흐름인 사건이 warn을 가득 채워
 * 정작 봐야 할 경고가 묻힌다.
 *
 * <p>PII 정책: 예외 메시지 원문에는 사용자가 보낸 값(전화번호·이름 등)이 섞여 들어온다.
 * 로그에는 어떤 필드가 왜 실패했는지만 남기고 값 자체는 남기지 않는다.
 */
@Slf4j
@RestControllerAdvice
public class GlobalExceptionHandler {

    private static final DisconnectedClientHelper DISCONNECTED_CLIENT_HELPER =
            new DisconnectedClientHelper(GlobalExceptionHandler.class.getName());

    /**
     * 켜면 거부된 요청 값까지 로그에 남긴다. local·dev 전용이며 prod는 항상 꺼둔다.
     * "어떤 필드가 왜 실패했는가"는 값 없이도 알 수 있고, 값이 꼭 필요한 조사는 재현으로 해결한다.
     */
    private final boolean includeRejectedValues;

    public GlobalExceptionHandler(
            @Value("${landy.logging.include-rejected-values:false}") boolean includeRejectedValues) {
        this.includeRejectedValues = includeRejectedValues;
    }

    /** 없는 경로 호출 → 404. catch-all(Exception)에 가로채여 500이 되지 않도록 먼저 잡는다. */
    @ExceptionHandler(NoResourceFoundException.class)
    public ProblemDetail handleNoResourceFoundException(NoResourceFoundException ignored) {
        ErrorCode errorCode = ErrorCode.NOT_FOUND;
        // 미매핑 경로는 RequestLoggingFilter가 method·요청 경로·404를 한 줄로 남긴다.
        // handler 기준 상대 경로인 resourcePath는 루트 요청에서 비어 있으므로 별도 예외 로그를 중복해 남기지 않는다.
        return toProblemDetail(errorCode, errorCode.getMessage());
    }

    /** 지원하지 않는 HTTP 메서드 → 405. */
    @ExceptionHandler(HttpRequestMethodNotSupportedException.class)
    public ProblemDetail handleHttpRequestMethodNotSupportedException(HttpRequestMethodNotSupportedException e) {
        ErrorCode errorCode = ErrorCode.METHOD_NOT_ALLOWED;
        log.info("[MethodNotSupported] : method={}", e.getMethod());
        return toProblemDetail(errorCode, errorCode.getMessage());
    }

    /** 지원하지 않는 요청 본문 형식(Content-Type) → 415. 클라이언트가 고칠 요청이므로 서버 오류로 남기지 않는다. */
    @ExceptionHandler(HttpMediaTypeNotSupportedException.class)
    public ProblemDetail handleHttpMediaTypeNotSupportedException(HttpMediaTypeNotSupportedException e) {
        ErrorCode errorCode = ErrorCode.UNSUPPORTED_MEDIA_TYPE;
        log.info("[UnsupportedMediaType] : contentType={}", e.getContentType());
        return toProblemDetail(errorCode, errorCode.getMessage());
    }

    /** 제공할 수 없는 응답 형식(Accept) → 406. 오류 응답은 Accept와 무관하게 problem JSON으로 쓴다. */
    @ExceptionHandler(HttpMediaTypeNotAcceptableException.class)
    public ProblemDetail handleHttpMediaTypeNotAcceptableException(HttpMediaTypeNotAcceptableException e) {
        ErrorCode errorCode = ErrorCode.NOT_ACCEPTABLE;
        log.info("[NotAcceptable] : supported={}", e.getSupportedMediaTypes());
        return toProblemDetail(errorCode, errorCode.getMessage());
    }

    /**
     * 경로 변수가 비어 있어 null로 변환됨(예: 공백만 있는 경로 세그먼트) → 400. handler 선언과 경로 템플릿이 맞지 않는 서버
     * 설정 오류는 기존처럼 500으로 남긴다.
     */
    @ExceptionHandler(MissingPathVariableException.class)
    public ProblemDetail handleMissingPathVariableException(MissingPathVariableException e) {
        if (!e.isMissingAfterConversion()) {
            return handleException(e);
        }
        ErrorCode errorCode = ErrorCode.PATH_VARIABLE_INVALID;
        log.info("[MissingPathVariable] : name={}", e.getVariableName());
        return toProblemDetail(errorCode, errorCode.getMessage());
    }

    /** 필수 쿼리 파라미터 누락 → 400. */
    @ExceptionHandler(MissingServletRequestParameterException.class)
    public ProblemDetail handleMissingServletRequestParameterException(MissingServletRequestParameterException e) {
        ErrorCode errorCode = ErrorCode.QUERY_PARAM_INVALID;
        log.info("[MissingQueryParam] : name={}, type={}", e.getParameterName(), e.getParameterType());
        return toProblemDetail(errorCode, errorCode.getMessage());
    }

    /** 필수 request header 누락 → 400. */
    @ExceptionHandler(MissingRequestHeaderException.class)
    public ProblemDetail handleMissingRequestHeaderException(MissingRequestHeaderException e) {
        ErrorCode errorCode = ErrorCode.INVALID_REQUEST;
        log.info("[MissingRequestHeader] : name={}", e.getHeaderName());
        return toProblemDetail(errorCode, errorCode.getMessage());
    }

    /** 쿼리 파라미터 타입 변환 실패 → 400. 그 외 위치의 타입 변환 실패는 일반 요청 오류로 처리한다. */
    @ExceptionHandler(MethodArgumentTypeMismatchException.class)
    public ProblemDetail handleMethodArgumentTypeMismatchException(MethodArgumentTypeMismatchException e) {
        ErrorCode errorCode = parameterErrorCode(e.getParameter());
        // 변환에 실패한 값 자체는 사용자 입력이므로 기본적으로 남기지 않고, 기대 타입만 남긴다.
        log.info(
                "[TypeMismatch] : name={}, requiredType={}{}",
                e.getName(),
                typeName(e.getRequiredType()),
                rejectedValueSuffix(", value=", e.getValue()));
        return toProblemDetail(errorCode, errorCode.getMessage());
    }

    /** 쿼리 파라미터 Bean Validation 실패 → 400. 그 외 위치의 검증 실패는 일반 요청 오류로 처리한다. */
    @ExceptionHandler(HandlerMethodValidationException.class)
    public ProblemDetail handleHandlerMethodValidationException(HandlerMethodValidationException e) {
        ErrorCode errorCode = e.getParameterValidationResults().stream()
                .map(ParameterValidationResult::getMethodParameter)
                .map(this::parameterErrorCode)
                .filter(code -> code != ErrorCode.INVALID_REQUEST)
                .findFirst()
                .orElse(ErrorCode.INVALID_REQUEST);
        log.info("[HandlerMethodValidation] : params=[{}]", describeInvalidParameters(e));
        return toProblemDetail(errorCode, errorCode.getMessage());
    }

    /** ConstraintViolationException은 요청 위치를 안정적으로 알기 어려워 일반 요청 오류로 처리한다. */
    @ExceptionHandler(ConstraintViolationException.class)
    public ProblemDetail handleConstraintViolationException(ConstraintViolationException e) {
        ErrorCode errorCode = ErrorCode.INVALID_REQUEST;
        log.info("[ConstraintViolation] : paths=[{}]", describeViolationPaths(e));
        return toProblemDetail(errorCode, errorCode.getMessage());
    }

    /** 본문 누락·JSON 파싱 실패는 같은 예외 타입이므로 메시지 판별 없이 본문 오류로 처리한다. */
    @ExceptionHandler(HttpMessageNotReadableException.class)
    public ProblemDetail handleHttpMessageNotReadableException(HttpMessageNotReadableException e) {
        ErrorCode errorCode = ErrorCode.REQUEST_BODY_INVALID;
        // 파싱 예외 메시지에는 실패 지점의 본문 원문이 섞여 들어오므로 기본적으로 원인 타입만 남긴다.
        if (includeRejectedValues) {
            log.info("[InvalidBody] : {}", e.getMessage());
        } else {
            log.info(
                    "[InvalidBody] : cause={}",
                    typeName(e.getMostSpecificCause().getClass()));
        }
        return toProblemDetail(errorCode, errorCode.getMessage());
    }

    /** 요청 본문 필드 검증 실패 → 400. 그 외 위치의 검증 실패는 일반 요청 오류로 처리한다. */
    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ProblemDetail handleMethodArgumentNotValidException(MethodArgumentNotValidException e) {
        ErrorCode errorCode =
                hasRequestBody(e.getParameter()) ? ErrorCode.REQUEST_BODY_INVALID : ErrorCode.INVALID_REQUEST;
        // 기본 메시지는 거부된 값까지 포함한 BindingResult 전체 덤프라, 필드명과 위반 제약만 추린다.
        log.info("[MethodArgumentNotValid] : fields=[{}]", describeFieldErrors(e.getBindingResult()));
        return toProblemDetail(errorCode, errorCode.getMessage());
    }

    /** DB 데드락·락 타임아웃 → 503. 재시도로 해소되는 일시 장애를 도메인 오류(중복 등)로 오인하지 않게 한다. */
    @ExceptionHandler(ConcurrencyFailureException.class)
    public ProblemDetail handleConcurrencyFailureException(ConcurrencyFailureException e) {
        ErrorCode errorCode = ErrorCode.TRANSIENT_CONFLICT;
        // 충돌한 SQL과 원인 체인은 스택트레이스에 담긴다. 예전에는 메시지만 남겨 어느 경로에서 난 충돌인지 알 수 없었다.
        log.warn("[ConcurrencyFailure] 재시도 가능한 DB 충돌", e);
        return toProblemDetail(errorCode, errorCode.getMessage());
    }

    @ExceptionHandler(BusinessException.class)
    public ProblemDetail handleBusinessException(BusinessException e) {
        ErrorCode errorCode = e.getErrorCode();
        // 요청 경로·상태는 RequestLoggingFilter의 접근 로그에 남고, 같은 traceId로 이 로그와 이어진다.
        if (ErrorCodeHttpMapper.statusOf(errorCode).is5xxServerError()) {
            // 서버·외부 연동 실패(FCM·Apple·SMS·저장소)는 catch-all에 닿지 않아도 추적 대상이다.
            // Sentry 전송은 SentryAppender(sentry-logback)가 담당한다.
            // 여기서 captureException을 또 부르면 같은 예외가 두 건으로 올라간다.
            log.error("[BusinessException] : code={}, message={}", errorCode, e.getMessage(), e);
            return toProblemDetail(errorCode, e.getMessage());
        }
        log.info("[BusinessException] : code={}, message={}", errorCode, e.getMessage());
        return toProblemDetail(errorCode, e.getMessage());
    }

    @ExceptionHandler(Exception.class)
    public ProblemDetail handleException(Exception e) {
        if (DISCONNECTED_CLIENT_HELPER.checkAndLogClientDisconnectedException(e)) {
            // 연결이 이미 끊겨 응답을 쓸 수 없다. 빈 결과로 예외만 소비해 500 응답 작성과 Sentry ERROR를 피한다.
            return null;
        }
        ErrorCode errorCode = ErrorCode.INTERNAL_ERROR;
        // 내부 메시지는 로그에만, 응답엔 일반 문구. Sentry 전송은 SentryAppender가 맡는다.
        log.error("[Exception] Unhandled exception", e);
        return toProblemDetail(errorCode, errorCode.getMessage());
    }

    /** 필드명과 위반한 제약을 남긴다. 거부된 값은 사용자 입력이라 기본적으로 남기지 않는다. */
    private String describeFieldErrors(BindingResult bindingResult) {
        return bindingResult.getFieldErrors().stream()
                .map(error -> error.getField() + ":" + constraintName(error)
                        + rejectedValueSuffix("=", error.getRejectedValue()))
                .collect(Collectors.joining(", "));
    }

    private String rejectedValueSuffix(String separator, Object rejectedValue) {
        return includeRejectedValues ? separator + rejectedValue : "";
    }

    private String constraintName(FieldError error) {
        String code = error.getCode();
        return code == null ? "invalid" : code;
    }

    private String describeInvalidParameters(HandlerMethodValidationException e) {
        return e.getParameterValidationResults().stream()
                .map(result -> result.getMethodParameter().getParameterName())
                .filter(name -> name != null)
                .collect(Collectors.joining(", "));
    }

    private String describeViolationPaths(ConstraintViolationException e) {
        if (e.getConstraintViolations() == null) {
            return "";
        }
        return e.getConstraintViolations().stream()
                .map(ConstraintViolation::getPropertyPath)
                .map(Object::toString)
                .collect(Collectors.joining(", "));
    }

    private String typeName(Class<?> type) {
        return type == null ? "unknown" : type.getSimpleName();
    }

    private ErrorCode parameterErrorCode(MethodParameter parameter) {
        if (hasRequestParam(parameter)) {
            return ErrorCode.QUERY_PARAM_INVALID;
        }
        if (hasPathVariable(parameter)) {
            return ErrorCode.PATH_VARIABLE_INVALID;
        }
        return ErrorCode.INVALID_REQUEST;
    }

    private boolean hasRequestParam(MethodParameter parameter) {
        return parameter != null && parameter.hasParameterAnnotation(RequestParam.class);
    }

    private boolean hasPathVariable(MethodParameter parameter) {
        return parameter != null && parameter.hasParameterAnnotation(PathVariable.class);
    }

    private boolean hasRequestBody(MethodParameter parameter) {
        return parameter != null && parameter.hasParameterAnnotation(RequestBody.class);
    }
}
