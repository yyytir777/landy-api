package com.landy.admin.global.exception;

import java.util.stream.Collectors;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.ConstraintViolation;
import jakarta.validation.ConstraintViolationException;

import org.hibernate.query.SemanticException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.MethodParameter;
import org.springframework.dao.ConcurrencyFailureException;
import org.springframework.dao.InvalidDataAccessApiUsageException;
import org.springframework.data.core.PropertyReferenceException;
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
import org.springframework.web.method.annotation.HandlerMethodValidationException;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.servlet.resource.NoResourceFoundException;
import org.springframework.web.util.DisconnectedClientHelper;

/**
 * 요청 형식 오류·DB 일시 충돌·처리되지 않은 예외를 사용자 API와 같은 ProblemDetail과 로그로 바꾼다.
 *
 * <p>관리자 경로의 이 오류들은 사용자 API의 공용 처리기가 변환해 왔다. 응답 바이트(status·type·title·detail)와 로그의 태그·레벨·
 * 문구를 그대로 유지해 운영 로그 검색과 클라이언트 처리가 바뀌지 않게 한다. logger 이름만 관리자 처리기 클래스 이름을 쓴다.
 *
 * <p>로그 레벨은 조치 주체로 정한다. 클라이언트가 고칠 4xx는 info, 미매핑 경로 404는 접근 로그만, 서버 문제인 5xx만 error로 남겨
 * SentryAppender가 전송한다. 사용자가 보낸 값은 {@code landy.logging.include-rejected-values}가 켜진 local·dev에서만 남긴다.
 */
public abstract class AdminRequestExceptionHandling {

    /** 관리자 요청 오류의 logger 이름. 메시지·태그·레벨은 사용자 API 오류 처리와 같고 logger 이름만 관리자 것을 쓴다. */
    static final String REQUEST_ERROR_LOGGER = AdminExceptionHandler.class.getName();

    private static final Logger log = LoggerFactory.getLogger(REQUEST_ERROR_LOGGER);

    /** Spring Data Pageable의 정렬 입력 이름이다. */
    private static final String SORT_PARAMETER = "sort";

    private static final DisconnectedClientHelper DISCONNECTED_CLIENT_HELPER =
            new DisconnectedClientHelper(REQUEST_ERROR_LOGGER);

    /** 켜면 거부된 요청 값까지 로그에 남긴다. local·dev 전용이며 prod는 항상 꺼둔다. */
    private final boolean includeRejectedValues;

    protected AdminRequestExceptionHandling(boolean includeRejectedValues) {
        this.includeRejectedValues = includeRejectedValues;
    }

    /** 없는 경로 호출 → 404. 미매핑 경로는 접근 로그가 method·경로·404를 남기므로 별도 예외 로그를 남기지 않는다. */
    @ExceptionHandler(NoResourceFoundException.class)
    public ProblemDetail handleNoResourceFoundException(NoResourceFoundException ignored) {
        return problem(AdminErrorCode.NOT_FOUND);
    }

    /** 지원하지 않는 HTTP 메서드 → 405. */
    @ExceptionHandler(HttpRequestMethodNotSupportedException.class)
    public ProblemDetail handleHttpRequestMethodNotSupportedException(HttpRequestMethodNotSupportedException e) {
        log.info("[MethodNotSupported] : method={}", e.getMethod());
        return problem(AdminErrorCode.METHOD_NOT_ALLOWED);
    }

    /** 지원하지 않는 요청 본문 형식(Content-Type) → 415. 클라이언트가 고칠 요청이므로 서버 오류로 남기지 않는다. */
    @ExceptionHandler(HttpMediaTypeNotSupportedException.class)
    public ProblemDetail handleHttpMediaTypeNotSupportedException(HttpMediaTypeNotSupportedException e) {
        log.info("[UnsupportedMediaType] : contentType={}", e.getContentType());
        return problem(AdminErrorCode.UNSUPPORTED_MEDIA_TYPE);
    }

    /** 제공할 수 없는 응답 형식(Accept) → 406. 오류 응답은 Accept와 무관하게 problem JSON으로 쓴다. */
    @ExceptionHandler(HttpMediaTypeNotAcceptableException.class)
    public ProblemDetail handleHttpMediaTypeNotAcceptableException(HttpMediaTypeNotAcceptableException e) {
        log.info("[NotAcceptable] : supported={}", e.getSupportedMediaTypes());
        return problem(AdminErrorCode.NOT_ACCEPTABLE);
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
        log.info("[MissingPathVariable] : name={}", e.getVariableName());
        return problem(AdminErrorCode.PATH_VARIABLE_INVALID);
    }

    /** 요청한 정렬(sort) 속성을 Spring Data가 엔티티 속성으로 해석하지 못함 → 400. */
    @ExceptionHandler(PropertyReferenceException.class)
    public ProblemDetail handlePropertyReferenceException(PropertyReferenceException e) {
        log.info("[InvalidSort] : property={}", e.getPropertyName());
        return problem(AdminErrorCode.QUERY_PARAM_INVALID);
    }

    /**
     * 정렬 입력이 있는 요청에서 JPQL 정렬에 붙은 속성 경로를 해석하지 못함 → 400. 선언된 JPQL은 기동할 때 검증되므로 실행 중의
     * 의미 오류는 클라이언트가 보낸 정렬에서만 생긴다. 그 밖의 잘못된 저장소 사용은 처리되지 않은 예외와 같이 500이다.
     */
    @ExceptionHandler(InvalidDataAccessApiUsageException.class)
    public ProblemDetail handleInvalidDataAccessApiUsageException(
            InvalidDataAccessApiUsageException e, HttpServletRequest request) {
        if (request.getParameter(SORT_PARAMETER) == null || !hasCause(e, SemanticException.class)) {
            return handleException(e);
        }
        log.info("[InvalidSort] : cause={}", typeName(e.getMostSpecificCause().getClass()));
        return problem(AdminErrorCode.QUERY_PARAM_INVALID);
    }

    /** 필수 쿼리 파라미터 누락 → 400. */
    @ExceptionHandler(MissingServletRequestParameterException.class)
    public ProblemDetail handleMissingServletRequestParameterException(MissingServletRequestParameterException e) {
        log.info("[MissingQueryParam] : name={}, type={}", e.getParameterName(), e.getParameterType());
        return problem(AdminErrorCode.QUERY_PARAM_INVALID);
    }

    /** 필수 request header 누락 → 400. */
    @ExceptionHandler(MissingRequestHeaderException.class)
    public ProblemDetail handleMissingRequestHeaderException(MissingRequestHeaderException e) {
        log.info("[MissingRequestHeader] : name={}", e.getHeaderName());
        return problem(AdminErrorCode.INVALID_REQUEST);
    }

    /** 쿼리 파라미터·경로 변수 타입 변환 실패 → 400. 그 외 위치는 일반 요청 오류로 처리한다. */
    @ExceptionHandler(MethodArgumentTypeMismatchException.class)
    public ProblemDetail handleMethodArgumentTypeMismatchException(MethodArgumentTypeMismatchException e) {
        AdminErrorCode errorCode = parameterErrorCode(e.getParameter());
        // 변환에 실패한 값 자체는 사용자 입력이므로 기본적으로 남기지 않고, 기대 타입만 남긴다.
        log.info(
                "[TypeMismatch] : name={}, requiredType={}{}",
                e.getName(),
                typeName(e.getRequiredType()),
                rejectedValueSuffix(", value=", e.getValue()));
        return problem(errorCode);
    }

    /** 쿼리 파라미터·경로 변수 Bean Validation 실패 → 400. 그 외 위치의 검증 실패는 일반 요청 오류로 처리한다. */
    @ExceptionHandler(HandlerMethodValidationException.class)
    public ProblemDetail handleHandlerMethodValidationException(HandlerMethodValidationException e) {
        AdminErrorCode errorCode = e.getParameterValidationResults().stream()
                .map(ParameterValidationResult::getMethodParameter)
                .map(this::parameterErrorCode)
                .filter(code -> code != AdminErrorCode.INVALID_REQUEST)
                .findFirst()
                .orElse(AdminErrorCode.INVALID_REQUEST);
        log.info("[HandlerMethodValidation] : params=[{}]", describeInvalidParameters(e));
        return problem(errorCode);
    }

    /** ConstraintViolationException은 요청 위치를 안정적으로 알기 어려워 일반 요청 오류로 처리한다. */
    @ExceptionHandler(ConstraintViolationException.class)
    public ProblemDetail handleConstraintViolationException(ConstraintViolationException e) {
        log.info("[ConstraintViolation] : paths=[{}]", describeViolationPaths(e));
        return problem(AdminErrorCode.INVALID_REQUEST);
    }

    /** 본문 누락·JSON 파싱 실패는 같은 예외 타입이므로 메시지 판별 없이 본문 오류로 처리한다. */
    @ExceptionHandler(HttpMessageNotReadableException.class)
    public ProblemDetail handleHttpMessageNotReadableException(HttpMessageNotReadableException e) {
        // 파싱 예외 메시지에는 실패 지점의 본문 원문이 섞여 들어오므로 기본적으로 원인 타입만 남긴다.
        if (includeRejectedValues) {
            log.info("[InvalidBody] : {}", e.getMessage());
        } else {
            log.info(
                    "[InvalidBody] : cause={}",
                    typeName(e.getMostSpecificCause().getClass()));
        }
        return problem(AdminErrorCode.REQUEST_BODY_INVALID);
    }

    /** 요청 본문 필드 검증 실패 → 400. 그 외 위치의 검증 실패는 일반 요청 오류로 처리한다. */
    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ProblemDetail handleMethodArgumentNotValidException(MethodArgumentNotValidException e) {
        AdminErrorCode errorCode =
                hasRequestBody(e.getParameter()) ? AdminErrorCode.REQUEST_BODY_INVALID : AdminErrorCode.INVALID_REQUEST;
        // 기본 메시지는 거부된 값까지 포함한 BindingResult 전체 덤프라, 필드명과 위반 제약만 추린다.
        log.info("[MethodArgumentNotValid] : fields=[{}]", describeFieldErrors(e.getBindingResult()));
        return problem(errorCode);
    }

    /** DB 데드락·락 타임아웃 → 503. 재시도로 해소되는 일시 장애를 도메인 오류로 오인하지 않게 한다. */
    @ExceptionHandler(ConcurrencyFailureException.class)
    public ProblemDetail handleConcurrencyFailureException(ConcurrencyFailureException e) {
        log.warn("[ConcurrencyFailure] 재시도 가능한 DB 충돌", e);
        return problem(AdminErrorCode.TRANSIENT_CONFLICT);
    }

    /** 처리되지 않은 예외 → 500. 이미 연결이 끊긴 클라이언트는 응답을 쓰지 않고 예외만 소비한다. */
    @ExceptionHandler(Exception.class)
    public ProblemDetail handleException(Exception e) {
        if (DISCONNECTED_CLIENT_HELPER.checkAndLogClientDisconnectedException(e)) {
            return null;
        }
        // 내부 메시지는 로그에만, 응답엔 일반 문구. Sentry 전송은 SentryAppender가 맡는다.
        log.error("[Exception] Unhandled exception", e);
        return problem(AdminErrorCode.INTERNAL_ERROR);
    }

    private static boolean hasCause(Throwable throwable, Class<? extends Throwable> causeType) {
        for (Throwable current = throwable; current != null; current = current.getCause()) {
            if (causeType.isInstance(current)) {
                return true;
            }
            if (current.getCause() == current) {
                return false;
            }
        }
        return false;
    }

    private static ProblemDetail problem(AdminErrorCode errorCode) {
        return AdminErrorCodeHttpMapper.toProblemDetail(errorCode, errorCode.getMessage());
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

    private static String constraintName(FieldError error) {
        String code = error.getCode();
        return code == null ? "invalid" : code;
    }

    private static String describeInvalidParameters(HandlerMethodValidationException e) {
        return e.getParameterValidationResults().stream()
                .map(result -> result.getMethodParameter().getParameterName())
                .filter(name -> name != null)
                .collect(Collectors.joining(", "));
    }

    private static String describeViolationPaths(ConstraintViolationException e) {
        if (e.getConstraintViolations() == null) {
            return "";
        }
        return e.getConstraintViolations().stream()
                .map(ConstraintViolation::getPropertyPath)
                .map(Object::toString)
                .collect(Collectors.joining(", "));
    }

    private static String typeName(Class<?> type) {
        return type == null ? "unknown" : type.getSimpleName();
    }

    private AdminErrorCode parameterErrorCode(MethodParameter parameter) {
        if (parameter != null && parameter.hasParameterAnnotation(RequestParam.class)) {
            return AdminErrorCode.QUERY_PARAM_INVALID;
        }
        if (parameter != null && parameter.hasParameterAnnotation(PathVariable.class)) {
            return AdminErrorCode.PATH_VARIABLE_INVALID;
        }
        return AdminErrorCode.INVALID_REQUEST;
    }

    private static boolean hasRequestBody(MethodParameter parameter) {
        return parameter != null && parameter.hasParameterAnnotation(RequestBody.class);
    }
}
