package com.landy.admin.global.http;

import java.util.List;

import jakarta.servlet.http.HttpServletRequest;

import org.springframework.http.server.PathContainer;
import org.springframework.web.util.ServletRequestPathUtils;
import org.springframework.web.util.pattern.PathPattern;
import org.springframework.web.util.pattern.PathPatternParser;

/**
 * landy-admin이 같은 서블릿에서 자기 인증·접근 로그·오류 변환으로 처리하는 경로다.
 *
 * <p>통합 실행에서는 사용자 API의 공통 인증·접근 로그가 이 경로를 건너뛰도록 {@code landy-admin.yml}의
 * {@code landy.web.excluded-path-patterns}에 같은 목록을 선언한다. 두 목록이 같은지는 테스트가 지킨다. 판정은 원시 URI 접두사가
 * 아니라 MVC가 handler를 찾을 때와 같은 파싱 경로(세그먼트 디코딩, {@code ;} 파라미터 제거)로 한다.
 */
public final class AdminHttpPaths {

    /** 관리자 API 경로다. */
    public static final String ADMIN_API = "/v1/admin/**";

    /** worker가 서명으로 인증하는 계약서 OCR 내부 callback 경로다. */
    public static final String CONTRACT_OCR_CALLBACK = "/internal/v1/contract-ocr/**";

    public static final List<String> OWNED = List.of(ADMIN_API, CONTRACT_OCR_CALLBACK);

    private static final PathPattern ADMIN_API_PATTERN = PathPatternParser.defaultInstance.parse(ADMIN_API);

    private static final List<PathPattern> OWNED_PATTERNS =
            OWNED.stream().map(PathPatternParser.defaultInstance::parse).toList();

    private AdminHttpPaths() {}

    /** 관리자 API 경로인지 판정한다. */
    public static boolean isAdminApi(HttpServletRequest request) {
        PathContainer path = pathWithinApplication(request);
        return path != null && ADMIN_API_PATTERN.matches(path);
    }

    /**
     * landy-admin이 처리하는 경로인지 판정한다. 디코딩할 수 없는 경로는 어느 handler에도 닿지 않으므로 소유하지 않는다고 보고, 사용자
     * API 접근 로그가 남기게 한다(web의 제외 판정도 같은 경로를 제외하지 않는다).
     */
    public static boolean isOwned(HttpServletRequest request) {
        PathContainer path = pathWithinApplication(request);
        return path != null && OWNED_PATTERNS.stream().anyMatch(pattern -> pattern.matches(path));
    }

    /**
     * 이미 MVC가 파싱해 둔 경로가 있으면 그 값을 쓰고, 필터 단계처럼 아직 없으면 캐시하지 않고 같은 규칙으로 파싱한다. 디코딩할 수
     * 없는 경로는 null이다.
     */
    private static PathContainer pathWithinApplication(HttpServletRequest request) {
        if (ServletRequestPathUtils.hasParsedRequestPath(request)) {
            return ServletRequestPathUtils.getParsedRequestPath(request).pathWithinApplication();
        }
        try {
            return ServletRequestPathUtils.parse(request).pathWithinApplication();
        } catch (IllegalArgumentException malformedPath) {
            return null;
        }
    }
}
