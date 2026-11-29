package com.landy.admin.global.auth;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

import io.swagger.v3.oas.annotations.Parameter;

/**
 * {@link AdminAuthenticationInterceptor}가 인증한 관리자 사용자 ID를 handler 인자로 받는다.
 *
 * <p>토큰을 다시 파싱하지 않고 인터셉터가 남긴 요청 속성을 읽는다. 사용자 API의 인증 인자와 같이 API 문서에는 표시하지 않는다.
 */
@Parameter(hidden = true)
@Target({ElementType.PARAMETER})
@Retention(RetentionPolicy.RUNTIME)
public @interface AdminUserId {}
