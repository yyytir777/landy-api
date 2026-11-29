package com.landy.web.global.logging;

import java.io.IOException;
import java.net.URLDecoder;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.HashSet;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import org.slf4j.MDC;
import org.springframework.core.MethodParameter;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpMethod;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.filter.OncePerRequestFilter;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.HandlerMapping;
import org.springframework.web.util.DisconnectedClientHelper;

import lombok.extern.slf4j.Slf4j;

import com.landy.web.global.config.ExcludedPathPatterns;
import com.landy.web.global.presentation.paging.PaginationRequest;

/**
 * 모든 HTTP 요청의 접근 로그와 실행 문맥(traceId)을 담당한다.
 *
 * <p>인터셉터가 아니라 필터인 이유: 인증 화이트리스트 경로(`/app/bootstrap`, 로그인 등)와
 * 인증에 실패한 요청도 접근 로그에 남아야 하기 때문이다. 인터셉터에서 찍으면
 * 인증을 통과한 요청만 기록되어, 정작 장애를 조사할 때 필요한 요청이 빠진다.
 *
 * <p>로그는 요청이 끝난 뒤 한 줄만 남긴다. 상태 코드와 소요 시간이 그 시점에야 확정되기 때문이다.
 *
 * <p>같은 서블릿을 쓰는 다른 실행 모듈이 자기 접근 로그로 남기는 경로({@link ExcludedPathPatterns})는 건너뛰어 한 요청에 접근 로그가
 * 두 줄 남지 않게 한다.
 */
@Slf4j
@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
public class RequestLoggingFilter extends OncePerRequestFilter {

    private static final DisconnectedClientHelper DISCONNECTED_CLIENT_HELPER =
            new DisconnectedClientHelper(RequestLoggingFilter.class.getName());

    /** 요청량이 많고 진단 가치가 없는 경로. 헬스체크(수 초 간격)와 메트릭 스크레이프(60초 간격)가 로그를 덮는 것을 막는다. */
    private static final Set<String> EXCLUDED_PREFIXES = Set.of("/actuator", "/scalar", "/v3/api-docs", "/favicon");

    /** Nginx와 애플리케이션이 요청·응답에서 공유하는 추적 ID 헤더. */
    private static final String TRACE_ID_HEADER = "X-Request-Id";

    private static final int NGINX_REQUEST_ID_LENGTH = 32;

    /** 접근 로그 한 줄이 공격자가 조절하는 request target 하나 때문에 과도하게 커지지 않게 한다. */
    private static final int MAX_LOGGED_QUERY_LENGTH = 512;

    private static final int MAX_LOGGED_REQUEST_TARGET_LENGTH = 1024;

    private static final String TRUNCATED_SUFFIX = "...";

    /** Nginx {@code $request_id} 형식만 승계해 클라이언트 입력이 로그 문맥에 임의로 들어오지 않게 한다. */
    private static final Pattern NGINX_REQUEST_ID = Pattern.compile("[0-9a-f]{32}");

    private static final Set<String> PAGING_QUERY_PARAMETERS = Set.of("page", "size", "sort");

    /** 다른 실행 모듈이 접근 로그를 남기는 경로다. */
    private final ExcludedPathPatterns excludedPathPatterns;

    public RequestLoggingFilter(ExcludedPathPatterns excludedPathPatterns) {
        this.excludedPathPatterns = excludedPathPatterns;
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        // CORS preflight는 애플리케이션 로직을 타지 않으므로 접근 로그 대상이 아니다.
        if (HttpMethod.OPTIONS.matches(request.getMethod())) {
            return true;
        }
        String uri = request.getRequestURI();
        return EXCLUDED_PREFIXES.stream().anyMatch(uri::startsWith) || excludedPathPatterns.matches(request);
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        String traceId = resolveTraceId(request);
        // core·batch·Logback과 같은 로그 키를 사용하되 web은 업무 구현의 LogContext를 참조하지 않는다.
        MDC.put("traceId", traceId);
        long startedAt = System.nanoTime();
        try {
            response.setHeader(TRACE_ID_HEADER, traceId);
            chain.doFilter(request, response);
            // @RestControllerAdvice가 처리한 예외도 여기로 온다. 상태 코드는 변환된 최종 값이다.
            logAccess(request, response.getStatus(), startedAt, null);
        } catch (Exception e) {
            if (!DISCONNECTED_CLIENT_HELPER.checkAndLogClientDisconnectedException(e)) {
                // 여기까지 온 예외는 GlobalExceptionHandler를 거치지 않았다(체인 바깥 필터·컨테이너 단계).
                // 이 시점의 response.getStatus()는 아직 확정 전이라 대개 200이므로, 컨테이너가 실제로
                // 만들 응답에 맞춰 500으로 기록한다. 그러지 않으면 접근 로그가 성공으로 보인다.
                logAccess(request, HttpServletResponse.SC_INTERNAL_SERVER_ERROR, startedAt, e);
            }
            throw e;
        } finally {
            MDC.clear();
        }
    }

    private void logAccess(HttpServletRequest request, int status, long startedAt, Exception failure) {
        long tookMs = (System.nanoTime() - startedAt) / 1_000_000;
        if (failure == null) {
            log.info("{} {} {} ({}ms)", request.getMethod(), requestTarget(request), status, tookMs);
            return;
        }
        // 예외 핸들러가 놓친 요청이므로 다른 곳에는 기록이 남지 않는다.
        log.error("{} {} {} ({}ms, unhandled)", request.getMethod(), requestTarget(request), status, tookMs, failure);
    }

    private String resolveTraceId(HttpServletRequest request) {
        String inbound = request.getHeader(TRACE_ID_HEADER);
        if (inbound != null
                && inbound.length() == NGINX_REQUEST_ID_LENGTH
                && NGINX_REQUEST_ID.matcher(inbound).matches()) {
            return inbound;
        }
        return UUID.randomUUID().toString();
    }

    private String requestTarget(HttpServletRequest request) {
        String path = sanitizeControlCharacters(request.getRequestURI());
        HandlerMethod handlerMethod = landyApiHandler(request);
        if (handlerMethod == null) {
            return truncate(path, MAX_LOGGED_REQUEST_TARGET_LENGTH);
        }
        String queryString = loggedQueryString(request.getQueryString(), declaredQueryParameterNames(handlerMethod));
        String target = path + (StringUtils.hasText(queryString) ? "?" + queryString : "");
        return truncate(target, MAX_LOGGED_REQUEST_TARGET_LENGTH);
    }

    /** 봇 스캔·프레임워크 오류 경로의 임의 query는 버리고, Landy가 제공하는 컨트롤러 요청만 진단 정보로 남긴다. */
    private HandlerMethod landyApiHandler(HttpServletRequest request) {
        Object handler = request.getAttribute(HandlerMapping.BEST_MATCHING_HANDLER_ATTRIBUTE);
        if (handler instanceof HandlerMethod handlerMethod
                && handlerMethod.getBeanType().getPackageName().startsWith("com.landy.")) {
            return handlerMethod;
        }
        return null;
    }

    private Set<String> declaredQueryParameterNames(HandlerMethod handlerMethod) {
        Set<String> parameterNames = new HashSet<>();
        for (MethodParameter parameter : handlerMethod.getMethodParameters()) {
            if (parameter.getParameterType() == PaginationRequest.class) {
                parameterNames.addAll(PAGING_QUERY_PARAMETERS);
                continue;
            }
            RequestParam requestParam = parameter.getParameterAnnotation(RequestParam.class);
            if (requestParam == null) {
                continue;
            }
            String explicitName = StringUtils.hasText(requestParam.name()) ? requestParam.name() : requestParam.value();
            String parameterName = StringUtils.hasText(explicitName) ? explicitName : parameter.getParameterName();
            if (StringUtils.hasText(parameterName)) {
                parameterNames.add(parameterName);
            }
        }
        return parameterNames;
    }

    /** raw query를 직접 남기지 않고, handler가 선언한 이름만 안전한 UTF-8 표현으로 다시 만든다. */
    private String loggedQueryString(String rawQuery, Set<String> declaredNames) {
        if (!StringUtils.hasText(rawQuery) || declaredNames.isEmpty()) {
            return "";
        }

        StringBuilder loggedQuery = new StringBuilder();
        for (String rawPair : rawQuery.split("&", -1)) {
            int separatorIndex = rawPair.indexOf('=');
            boolean hasValueSeparator = separatorIndex >= 0;
            String rawName = hasValueSeparator ? rawPair.substring(0, separatorIndex) : rawPair;
            String rawValue = hasValueSeparator ? rawPair.substring(separatorIndex + 1) : "";
            try {
                String name = URLDecoder.decode(rawName, StandardCharsets.UTF_8);
                if (!declaredNames.contains(name)) {
                    continue;
                }
                String decodedValue = URLDecoder.decode(rawValue, StandardCharsets.UTF_8);
                if (!loggedQuery.isEmpty()) {
                    loggedQuery.append('&');
                }
                loggedQuery.append(URLEncoder.encode(name, StandardCharsets.UTF_8));
                if (hasValueSeparator) {
                    loggedQuery.append('=').append(URLEncoder.encode(decodedValue, StandardCharsets.UTF_8));
                }
            } catch (IllegalArgumentException malformedEncoding) {
                // 잘못된 percent encoding은 컨테이너별 파싱 결과가 달라질 수 있으므로 로그에서 제외한다.
            }
        }
        return truncate(loggedQuery.toString(), MAX_LOGGED_QUERY_LENGTH);
    }

    private String sanitizeControlCharacters(String value) {
        StringBuilder sanitized = new StringBuilder(value.length());
        for (int index = 0; index < value.length(); index++) {
            char character = value.charAt(index);
            if (Character.isISOControl(character)) {
                sanitized.append(String.format("%%%02X", (int) character));
            } else {
                sanitized.append(character);
            }
        }
        return sanitized.toString();
    }

    private String truncate(String value, int maxLength) {
        if (value.length() <= maxLength) {
            return value;
        }
        return value.substring(0, maxLength - TRUNCATED_SUFFIX.length()) + TRUNCATED_SUFFIX;
    }
}
