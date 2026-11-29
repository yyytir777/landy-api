package com.landy.admin.global.auth;

import org.springframework.core.MethodParameter;
import org.springframework.web.bind.support.WebDataBinderFactory;
import org.springframework.web.context.request.NativeWebRequest;
import org.springframework.web.context.request.RequestAttributes;
import org.springframework.web.method.support.HandlerMethodArgumentResolver;
import org.springframework.web.method.support.ModelAndViewContainer;

import com.landy.admin.global.exception.AdminErrorCode;
import com.landy.admin.global.exception.AdminException;

/**
 * {@link AdminUserId} 인자에 관리자 인증이 남긴 사용자 ID를 넣는다.
 *
 * <p>인증을 거치지 않은 handler에 쓰이면 값이 없으므로, 사용자 API의 인증 인자와 같이 ACCESS_TOKEN_INVALID로 거절한다.
 */
public class AdminUserIdArgumentResolver implements HandlerMethodArgumentResolver {

    @Override
    public boolean supportsParameter(MethodParameter parameter) {
        return parameter.hasParameterAnnotation(AdminUserId.class);
    }

    @Override
    public Long resolveArgument(
            MethodParameter parameter,
            ModelAndViewContainer mavContainer,
            NativeWebRequest webRequest,
            WebDataBinderFactory binderFactory) {
        Object userId = webRequest.getAttribute(AdminRequestAttributes.ADMIN_USER_ID, RequestAttributes.SCOPE_REQUEST);
        if (userId == null) {
            throw AdminException.of(AdminErrorCode.ACCESS_TOKEN_INVALID);
        }
        return (Long) userId;
    }
}
