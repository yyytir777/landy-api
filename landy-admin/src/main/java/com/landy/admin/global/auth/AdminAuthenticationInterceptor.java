package com.landy.admin.global.auth;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import org.slf4j.MDC;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.stereotype.Component;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.HandlerInterceptor;
import org.springframework.web.servlet.resource.ResourceHttpRequestHandler;

import lombok.RequiredArgsConstructor;

import com.landy.admin.domain.type.AdminUserStatus;
import com.landy.admin.domain.type.UserRole;
import com.landy.admin.global.exception.AdminErrorCode;
import com.landy.admin.global.exception.AdminException;
import com.landy.admin.global.http.AdminHttpPaths;
import com.landy.admin.infra.persistence.AdminUserAccountRepository;
import com.landy.admin.infra.persistence.AdminUserAccountRepository.ActiveAccess;

/**
 * 관리자 API의 인증과 인가를 한 번에 처리한다. 사용자 API 인증 뒤에 관리자 인가가 돌던 순서와 판정을 그대로 유지한다.
 *
 * <ol>
 *   <li>정적 리소스 handler와 CORS preflight는 통과시킨다. 없는 관리자 주소는 인증 오류가 아니라 MVC 404로 끝난다.
 *   <li>Authorization 헤더가 {@code "Bearer "}로 시작하지 않으면 서명 검증·DB 조회 전에 ACCESS_TOKEN_MISSING이다.
 *   <li>사용자 API와 같은 access 토큰 검증, 삭제되지 않은 사용자 확인(USER_NOT_FOUND), 전화번호 인증 전 사용자
 *       거절(PHONE_VERIFICATION_REQUIRED)을 이 순서로 한다. 인증 전 가입 초안은 역할과 무관하게 전화번호 인증 오류다.
 *   <li>인증된 사용자 ID를 요청 속성과 MDC {@code userId}에 남긴 뒤 역할을 확인한다. 그래서 권한 없음(ADMIN_FORBIDDEN) 접근
 *       로그에도 사용자 ID가 남는다. 역할은 요청마다 DB에서 읽어 권한 회수가 즉시 반영된다(토큰에 역할 없음).
 * </ol>
 *
 * <p>적용 범위는 관리자 API 경로와 관리자 컨트롤러 handler다. 경로 표기나 매핑이 바뀌어 관리자 handler가 다른 경로에 노출돼도
 * handler 타입으로 다시 막아 인증 없이 실행되지 않는다.
 */
@Component
@RequiredArgsConstructor
public class AdminAuthenticationInterceptor implements HandlerInterceptor {

    /** 관리자 컨트롤러 패키지다. 이 패키지의 handler는 경로와 무관하게 관리자 인증을 거친다. */
    private static final String ADMIN_HANDLER_PACKAGE = "com.landy.admin.presentation";

    /** core·배치·Logback과 공유하는 실행 문맥 키다. */
    private static final String MDC_USER_ID = "userId";

    private final AdminJwtCodec adminJwtCodec;
    private final AdminUserAccountRepository adminUserAccountRepository;

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) {
        // 정적 리소스 handler는 존재하는 파일을 응답하거나 없는 경로를 404로 처리한다. 인증을 요구하면 없는 주소가 401이 된다.
        if (handler instanceof ResourceHttpRequestHandler) {
            return true;
        }

        // CORS preflight는 인증 대상이 아니다.
        if (HttpMethod.OPTIONS.matches(request.getMethod())) {
            return true;
        }

        if (!requiresAdmin(request, handler)) {
            return true;
        }

        String accessToken = adminJwtCodec.extractBearerToken(request.getHeader(HttpHeaders.AUTHORIZATION));
        Long userId = adminJwtCodec.parseAccessUserId(accessToken);
        ActiveAccess access = adminUserAccountRepository
                .findActiveAccess(userId)
                .orElseThrow(() -> AdminException.of(AdminErrorCode.USER_NOT_FOUND));
        if (access.getUserStatus() == AdminUserStatus.DRAFT) {
            throw AdminException.of(AdminErrorCode.PHONE_VERIFICATION_REQUIRED);
        }

        request.setAttribute(AdminRequestAttributes.ADMIN_USER_ID, userId);
        // 접근 로그 자체는 접근 로그 필터가 남긴다. 여기서는 그 로그와 이후 모든 로그에 userId가 따라붙도록 실행 문맥만 채운다.
        MDC.put(MDC_USER_ID, userId.toString());

        if (access.getRole() != UserRole.ADMIN) {
            throw AdminException.of(AdminErrorCode.ADMIN_FORBIDDEN);
        }
        return true;
    }

    private static boolean requiresAdmin(HttpServletRequest request, Object handler) {
        if (handler instanceof HandlerMethod handlerMethod && isAdminHandler(handlerMethod.getBeanType())) {
            return true;
        }
        return AdminHttpPaths.isAdminApi(request);
    }

    private static boolean isAdminHandler(Class<?> handlerType) {
        String packageName = handlerType.getPackageName();
        return packageName.equals(ADMIN_HANDLER_PACKAGE) || packageName.startsWith(ADMIN_HANDLER_PACKAGE + ".");
    }
}
