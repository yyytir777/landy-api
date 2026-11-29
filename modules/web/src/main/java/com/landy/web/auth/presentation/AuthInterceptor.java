package com.landy.web.auth.presentation;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import org.slf4j.MDC;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;
import org.springframework.web.servlet.HandlerInterceptor;
import org.springframework.web.servlet.resource.ResourceHttpRequestHandler;

import lombok.RequiredArgsConstructor;

import com.landy.usecases.auth.application.AuthUseCase;
import com.landy.usecases.global.exception.BusinessException;
import com.landy.usecases.global.exception.ErrorCode;

@Component
@RequiredArgsConstructor
public class AuthInterceptor implements HandlerInterceptor {

    /** 인증된 userId를 보관하는 request attribute 키. {@link AuthArgumentResolver}가 꺼내 쓴다. */
    public static final String USER_ID = "userId";

    private final AuthUseCase authUseCase;

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) {
        // classpath의 static 파일과 존재하지 않는 리소스는 MVC의 resource handler가 각각 응답하거나 404로 처리한다.
        // 경로·확장자를 인증 예외에 계속 추가하지 않도록 정적 리소스 handler 자체를 공개 경계로 삼는다.
        if (handler instanceof ResourceHttpRequestHandler) {
            return true;
        }

        // CORS preflight는 인증 대상이 아니다.
        if (HttpMethod.OPTIONS.matches(request.getMethod())) {
            return true;
        }

        String authorizationHeader = request.getHeader(HttpHeaders.AUTHORIZATION);
        if (!StringUtils.hasText(authorizationHeader) || !authorizationHeader.startsWith("Bearer ")) {
            throw BusinessException.of(ErrorCode.ACCESS_TOKEN_MISSING);
        }

        // header에서 'Bearer ' 자르기
        String accessToken = authorizationHeader.substring(7).trim();

        // 토큰 검증(서명·만료·타입) + userId 추출을 여기서 한 번만 수행하고 attribute에 저장한다.
        // 보호 API에는 ACCESS 토큰만 허용한다(refresh 토큰으로는 통과 불가).
        boolean draftAllowed = isDraftAllowed(request.getRequestURI());
        Long userId = authUseCase.authenticate(accessToken, draftAllowed);
        request.setAttribute(USER_ID, userId);
        // 접근 로그 자체는 RequestLoggingFilter가 남긴다. 여기서는 그 로그와 이후 모든 로그에
        // userId가 따라붙도록 실행 문맥만 채운다.
        if (userId != null) {
            MDC.put("userId", userId.toString());
        }
        return true;
    }

    private boolean isDraftAllowed(String requestUri) {
        return requestUri.equals("/v1/auth/phone-verifications/confirm") || requestUri.equals("/v1/auth/logout");
    }
}
