package com.landy.web.global.config;

import java.util.List;
import java.util.stream.Stream;

import org.springframework.context.annotation.Configuration;
import org.springframework.web.method.support.HandlerMethodArgumentResolver;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

import lombok.RequiredArgsConstructor;

import com.landy.web.auth.presentation.AuthArgumentResolver;
import com.landy.web.auth.presentation.AuthInterceptor;
import com.landy.web.global.presentation.paging.PaginationArgumentResolver;

/**
 * 모든 HTTP 진입점이 공유하는 인증과 argument resolver를 등록한다.
 * 같은 서블릿을 쓰는 다른 실행 모듈이 자기 인증으로 처리하는 경로는 {@link ExcludedPathPatterns} 설정으로 받아 공통 인증에서
 * 제외한다. web은 그 실행 모듈의 경로·타입을 알지 않는다.
 */
@Configuration
@RequiredArgsConstructor
public class WebMvcConfig implements WebMvcConfigurer {

    private static final int AUTHENTICATION_ORDER = 0;

    private static final List<String> WHITE_LIST = List.of(
            "/app/bootstrap",
            "/webhooks/revenuecat",
            "/v1/auth/login",
            "/v1/auth/phone-verifications",
            "/v1/auth/refresh",
            "/v1/maintenance-vendors",
            "/v1/maintenance-vendors/map",
            "/v1/maintenance-vendors/map/clusters",
            "/v3/api-docs/**",
            "/scalar/**",
            "/error");

    private final AuthInterceptor authInterceptor;

    /** 다른 실행 모듈이 자기 인증으로 처리한다고 선언한 경로다. */
    private final ExcludedPathPatterns excludedPathPatterns;

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        registry.addInterceptor(authInterceptor)
                .addPathPatterns("/**")
                .excludePathPatterns(authenticationExcludedPathPatterns())
                .order(AUTHENTICATION_ORDER);
    }

    @Override
    public void addArgumentResolvers(List<HandlerMethodArgumentResolver> resolvers) {
        resolvers.add(new AuthArgumentResolver());
        resolvers.add(new PaginationArgumentResolver());
    }

    private List<String> authenticationExcludedPathPatterns() {
        return Stream.concat(WHITE_LIST.stream(), excludedPathPatterns.patterns().stream())
                .distinct()
                .toList();
    }
}
