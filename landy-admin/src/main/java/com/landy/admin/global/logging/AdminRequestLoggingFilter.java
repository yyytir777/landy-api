package com.landy.admin.global.logging;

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

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.MethodParameter;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.data.domain.Pageable;
import org.springframework.http.HttpMethod;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.filter.OncePerRequestFilter;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.HandlerMapping;
import org.springframework.web.util.DisconnectedClientHelper;

import com.landy.admin.global.config.AdminStandalone;
import com.landy.admin.global.http.AdminHttpPaths;

/**
 * 관리자 HTTP 요청의 접근 로그와 실행 문맥(traceId)을 담당한다. 사용자 API의 접근 로그와 형식·규칙이 같다.
 *
 * <p>인터셉터가 아니라 필터인 이유는 인증에 실패한 요청과 서명 검증에 실패한 내부 callback도 접근 로그에 남아야 하기 때문이다.
 * 로그는 상태 코드와 소요 시간이 확정된 요청 끝에 한 줄만 남긴다.
 *
 * <p>적용 범위는 통합 실행에서는 관리자 소유 경로({@link AdminHttpPaths#OWNED})뿐이고, 사용자 API의 접근 로그는 같은 목록을 설정으로
 * 받아 건너뛴다. 단독 실행에서는 관리자 실행이 받는 모든 요청을 맡는다. 어느 쪽이든 한 요청에 접근 로그는 한 줄이다.
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
public class AdminRequestLoggingFilter extends OncePerRequestFilter {

    /** 관리자 접근 로그의 logger 이름. 메시지 형식·레벨은 사용자 API 접근 로그와 같고 logger 이름만 관리자 것을 쓴다. */
    static final String ACCESS_LOG_LOGGER = AdminRequestLoggingFilter.class.getName();

    private static final Logger log = LoggerFactory.getLogger(ACCESS_LOG_LOGGER);

    private static final DisconnectedClientHelper DISCONNECTED_CLIENT_HELPER =
            new DisconnectedClientHelper(ACCESS_LOG_LOGGER);

    /** 요청량이 많고 진단 가치가 없는 경로. 헬스체크와 메트릭 스크레이프가 로그를 덮는 것을 막는다. */
    private static final Set<String> EXCLUDED_PREFIXES = Set.of("/actuator", "/scalar", "/v3/api-docs", "/favicon");

    /** Nginx와 애플리케이션이 요청·응답에서 공유하는 추적 ID 헤더. */
    private static final String TRACE_ID_HEADER = "X-Request-Id";

    /** core·배치·Logback과 공유하는 실행 문맥 키다. */
    private static final String MDC_TRACE_ID = "traceId";

    private static final int NGINX_REQUEST_ID_LENGTH = 32;

    /** 접근 로그 한 줄이 공격자가 조절하는 request target 하나 때문에 과도하게 커지지 않게 한다. */
    private static final int MAX_LOGGED_QUERY_LENGTH = 512;

    private static final int MAX_LOGGED_REQUEST_TARGET_LENGTH = 1024;

    private static final String TRUNCATED_SUFFIX = "...";

    /** Nginx {@code $request_id} 형식만 승계해 클라이언트 입력이 로그 문맥에 임의로 들어오지 않게 한다. */
    private static final Pattern NGINX_REQUEST_ID = Pattern.compile("[0-9a-f]{32}");

    /** 관리자 목록의 Spring Data {@link Pageable}이 읽는 query 이름이다. */
    private static final Set<String> PAGEABLE_QUERY_PARAMETERS = Set.of("page", "size", "sort");

    /** 검색 원문은 개인 신원·주소·알림 제목을 포함할 수 있으므로 선언된 query여도 값은 기록하지 않는다. */
    private static final Set<String> REDACTED_QUERY_PARAMETERS = Set.of("keyword", "email", "phone");

    private static final String REDACTED_QUERY_VALUE = "[REDACTED]";

    /** 단독 실행이면 모든 경로, 통합 실행이면 관리자 소유 경로만 맡는다. */
    private final boolean standalone;

    public AdminRequestLoggingFilter(@Value("${" + AdminStandalone.PROPERTY + ":false}") boolean standalone) {
        this.standalone = standalone;
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        // CORS preflight는 애플리케이션 로직을 타지 않으므로 접근 로그 대상이 아니다.
        if (HttpMethod.OPTIONS.matches(request.getMethod())) {
            return true;
        }
        String uri = request.getRequestURI();
        if (EXCLUDED_PREFIXES.stream().anyMatch(uri::startsWith)) {
            return true;
        }
        return !standalone && !AdminHttpPaths.isOwned(request);
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        String traceId = resolveTraceId(request);
        MDC.put(MDC_TRACE_ID, traceId);
        long startedAt = System.nanoTime();
        try {
            response.setHeader(TRACE_ID_HEADER, traceId);
            chain.doFilter(request, response);
            // 예외 처리기가 변환한 예외도 여기로 온다. 상태 코드는 변환된 최종 값이다.
            logAccess(request, response.getStatus(), startedAt, null);
        } catch (Exception e) {
            if (!DISCONNECTED_CLIENT_HELPER.checkAndLogClientDisconnectedException(e)) {
                // 여기까지 온 예외는 예외 처리기를 거치지 않았다(체인 바깥 필터·컨테이너 단계). 이 시점의 상태는 아직 확정 전이라
                // 대개 200이므로, 컨테이너가 실제로 만들 응답에 맞춰 500으로 기록한다.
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
        // 예외 처리기가 놓친 요청이므로 다른 곳에는 기록이 남지 않는다.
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
        HandlerMethod handlerMethod = landyHandler(request);
        if (handlerMethod == null) {
            return truncate(path, MAX_LOGGED_REQUEST_TARGET_LENGTH);
        }
        String queryString = loggedQueryString(request.getQueryString(), declaredQueryParameterNames(handlerMethod));
        String target = path + (StringUtils.hasText(queryString) ? "?" + queryString : "");
        return truncate(target, MAX_LOGGED_REQUEST_TARGET_LENGTH);
    }

    /** 봇 스캔·프레임워크 오류 경로의 임의 query는 버리고, Landy가 제공하는 컨트롤러 요청만 진단 정보로 남긴다. */
    private HandlerMethod landyHandler(HttpServletRequest request) {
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
            if (Pageable.class.isAssignableFrom(parameter.getParameterType())) {
                parameterNames.addAll(PAGEABLE_QUERY_PARAMETERS);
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

    /** 선언된 이름만 남기고 검색·연락처는 가린다. ID·페이지·날짜 등 진단 값은 안전한 UTF-8 표현으로 유지한다. */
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
                    String loggedValue = REDACTED_QUERY_PARAMETERS.contains(name)
                            ? REDACTED_QUERY_VALUE
                            : URLEncoder.encode(decodedValue, StandardCharsets.UTF_8);
                    loggedQuery.append('=').append(loggedValue);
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
