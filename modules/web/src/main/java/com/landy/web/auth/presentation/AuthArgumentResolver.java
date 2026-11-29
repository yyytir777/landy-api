package com.landy.web.auth.presentation;

import org.jspecify.annotations.Nullable;
import org.springframework.core.MethodParameter;
import org.springframework.web.bind.support.WebDataBinderFactory;
import org.springframework.web.context.request.NativeWebRequest;
import org.springframework.web.context.request.RequestAttributes;
import org.springframework.web.method.support.HandlerMethodArgumentResolver;
import org.springframework.web.method.support.ModelAndViewContainer;

import com.landy.usecases.global.exception.BusinessException;
import com.landy.usecases.global.exception.ErrorCode;

public class AuthArgumentResolver implements HandlerMethodArgumentResolver {

    @Override
    public boolean supportsParameter(MethodParameter parameter) {
        return parameter.hasParameterAnnotation(Auth.class);
    }

    @Override
    public @Nullable Long resolveArgument(
            @Nullable MethodParameter parameter,
            @Nullable ModelAndViewContainer mavContainer,
            NativeWebRequest webRequest,
            @Nullable WebDataBinderFactory binderFactory) {
        // AuthInterceptor가 인증을 마치고 넣어둔 userId를 그대로 사용한다 (토큰 재파싱 없음).
        // @Auth는 인터셉터가 적용되는(= 화이트리스트에 없는) 경로에서만 쓰여야 한다.
        Object userId = webRequest.getAttribute(AuthInterceptor.USER_ID, RequestAttributes.SCOPE_REQUEST);
        if (userId == null) {
            throw BusinessException.of(ErrorCode.ACCESS_TOKEN_INVALID);
        }
        return (Long) userId;
    }
}
