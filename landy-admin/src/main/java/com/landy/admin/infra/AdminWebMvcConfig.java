package com.landy.admin.infra;

import java.util.List;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.domain.Pageable;
import org.springframework.data.web.config.PageableHandlerMethodArgumentResolverCustomizer;
import org.springframework.web.method.support.HandlerMethodArgumentResolver;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

import lombok.RequiredArgsConstructor;

import com.landy.admin.global.auth.AdminAuthenticationInterceptor;
import com.landy.admin.global.auth.AdminUserIdArgumentResolver;

/**
 * 관리자 API의 인증·인가와 관리자 인자 해석을 등록한다.
 *
 * <p>관리자 인증은 모든 경로에 등록하고 인터셉터가 관리자 API 경로와 관리자 handler에만 적용한다. 사용자 API의 공통 인증은
 * {@code landy-admin.yml}의 제외 경로 설정으로 관리자 경로를 건너뛰므로 두 인증이 같은 요청에 겹치지 않는다.
 *
 * <p>관리자 목록 API만 Spring Data {@link Pageable}로 페이지를 받으므로 그 입력 규칙(1부터 세는 page)도 여기서 등록한다.
 * 사용자 API는 web의 {@code PaginationRequest}를 쓴다.
 */
@Configuration
@RequiredArgsConstructor
public class AdminWebMvcConfig implements WebMvcConfigurer {

    /** 사용자 API 인증과 같은 순서다. callback 서명 확인(guard)은 이보다 먼저 실행된다. */
    public static final int AUTHENTICATION_ORDER = 0;

    private final AdminAuthenticationInterceptor adminAuthenticationInterceptor;

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        registry.addInterceptor(adminAuthenticationInterceptor)
                .addPathPatterns("/**")
                .order(AUTHENTICATION_ORDER);
    }

    @Override
    public void addArgumentResolvers(List<HandlerMethodArgumentResolver> resolvers) {
        resolvers.add(new AdminUserIdArgumentResolver());
    }

    /**
     * 관리자 화면은 page를 1부터 보낸다. 이 빈이 있으면 Boot의 속성 기반 customizer는 등록되지 않으므로 나머지 값은
     * resolver 기본값(page·size 이름, 기본 크기 20, 최대 2000)을 그대로 쓴다.
     */
    @Bean
    static PageableHandlerMethodArgumentResolverCustomizer adminPageableCustomizer() {
        return resolver -> resolver.setOneIndexedParameters(true);
    }
}
