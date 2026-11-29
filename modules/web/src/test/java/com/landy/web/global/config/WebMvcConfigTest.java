package com.landy.web.global.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.handler.MappedInterceptor;
import org.springframework.web.util.ServletRequestPathUtils;

import com.landy.usecases.auth.application.AuthUseCase;
import com.landy.web.auth.presentation.AuthInterceptor;

/** 공통 인증 제외 경로는 web의 공통 경로와 실행 모듈이 설정으로 선언한 경로만으로 정해진다. */
class WebMvcConfigTest {

    private static final String CONTRACT_OCR_CALLBACK = "/internal/v1/contract-ocr/attempts/1/analysis-completion";

    private static final ExcludedPathPatterns NONE = new ExcludedPathPatterns(List.of());

    private final AuthInterceptor authInterceptor = new AuthInterceptor(mock(AuthUseCase.class));

    @ParameterizedTest
    @ValueSource(
            strings = {
                "/app/bootstrap",
                "/v1/auth/login",
                "/v1/auth/phone-verifications",
                "/v1/auth/refresh",
                "/v1/maintenance-vendors",
                "/v1/maintenance-vendors/map",
                "/v1/maintenance-vendors/map/clusters",
                "/v1/maintenance%2Dvendors",
                "/v1/maintenance-vendors;view=map",
                "/v3/api-docs/probe",
                "/scalar/probe",
                "/error"
            })
    void commonPublicPathsSkipAuthenticationWithoutAnyExecutionModule(String path) {
        assertThat(authenticates(new WebMvcConfig(authInterceptor, NONE), path)).isFalse();
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "/v1/maintenance-vendors/42",
                "/v1/maintenance-vendors-extra",
                "/v1/maintenance-vendors/",
                "/v1/maintenance-requests",
                "/v1/properties"
            })
    void vendorWhitelistDoesNotExcludeDetailsOrOtherUserPaths(String path) {
        assertThat(authenticates(new WebMvcConfig(authInterceptor, NONE), path)).isTrue();
    }

    @Test
    void vendorWhitelistMatchesWithinTheApplicationRegardlessOfQueryParameters() {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/landy/v1/maintenance-vendors");
        request.setContextPath("/landy");
        request.setQueryString("keyword=repair");

        assertThat(authenticates(new WebMvcConfig(authInterceptor, NONE), request))
                .isFalse();
    }

    @Test
    void executionModulePathRequiresAuthenticationUntilThatModuleDeclaresIt() {
        WebMvcConfig webOnly = new WebMvcConfig(authInterceptor, NONE);
        WebMvcConfig withCallbackModule =
                new WebMvcConfig(authInterceptor, new ExcludedPathPatterns(List.of("/internal/v1/contract-ocr/**")));

        assertThat(authenticates(webOnly, CONTRACT_OCR_CALLBACK)).isTrue();
        assertThat(authenticates(withCallbackModule, CONTRACT_OCR_CALLBACK)).isFalse();
        assertThat(authenticates(withCallbackModule, "/v1/me")).isTrue();
    }

    @Test
    void configuredExcludedPathsSkipAuthenticationWithTheParsedPathOnly() {
        WebMvcConfig withExcludedPaths = new WebMvcConfig(
                authInterceptor, new ExcludedPathPatterns(List.of("/v1/other-module/**", "/internal/v1/x/**")));

        assertThat(authenticates(withExcludedPaths, "/v1/other-module/users")).isFalse();
        assertThat(authenticates(withExcludedPaths, "/internal/v1/x/tasks/1")).isFalse();
        // 디코딩·;파라미터 제거 뒤 같은 경로이면 MVC도 같은 handler로 보내므로 제외도 같게 판정한다.
        assertThat(authenticates(withExcludedPaths, "/v1/other%2Dmodule/users")).isFalse();
        assertThat(authenticates(withExcludedPaths, "/v1/other-module;x/users")).isFalse();
        assertThat(authenticates(withExcludedPaths, "/v1/other-modules/users")).isTrue();
        assertThat(authenticates(withExcludedPaths, "/v1/me")).isTrue();
    }

    @Test
    void excludedPathsDefaultToNothingAndAreBoundFromTheSettingList() {
        assertThat(new ExcludedPathPatterns(new MockEnvironment()).patterns()).isEmpty();
        MockEnvironment environment = new MockEnvironment()
                .withProperty(ExcludedPathPatterns.PROPERTY + "[0]", "/v1/a/**")
                .withProperty(ExcludedPathPatterns.PROPERTY + "[1]", "/v1/b/**");
        assertThat(new ExcludedPathPatterns(environment).patterns()).containsExactly("/v1/a/**", "/v1/b/**");
    }

    private boolean authenticates(WebMvcConfig config, String path) {
        return authenticates(config, new MockHttpServletRequest("GET", path));
    }

    private boolean authenticates(WebMvcConfig config, MockHttpServletRequest request) {
        InspectableInterceptorRegistry registry = new InspectableInterceptorRegistry();
        config.addInterceptors(registry);
        ServletRequestPathUtils.parseAndCache(request);
        return registry.interceptors().stream()
                .map(MappedInterceptor.class::cast)
                .filter(interceptor -> interceptor.getInterceptor() == authInterceptor)
                .anyMatch(interceptor -> interceptor.matches(request));
    }

    private static final class InspectableInterceptorRegistry extends InterceptorRegistry {

        List<Object> interceptors() {
            return getInterceptors();
        }
    }
}
