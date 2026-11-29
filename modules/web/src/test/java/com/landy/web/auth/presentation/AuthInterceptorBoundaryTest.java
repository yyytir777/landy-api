package com.landy.web.auth.presentation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;
import org.slf4j.MDC;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.web.servlet.resource.ResourceHttpRequestHandler;

import com.landy.usecases.auth.application.AuthUseCase;
import com.landy.usecases.global.exception.BusinessException;
import com.landy.usecases.global.exception.ErrorCode;

class AuthInterceptorBoundaryTest {

    @Test
    void protectedRequestDelegatesTokenAndVerifiedUserRequirement() {
        AuthUseCase authUseCase = mock(AuthUseCase.class);
        when(authUseCase.authenticate("access", false)).thenReturn(7L);
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/v1/me");
        request.addHeader("Authorization", "Bearer  access ");
        try {
            assertThat(new AuthInterceptor(authUseCase).preHandle(request, new MockHttpServletResponse(), new Object()))
                    .isTrue();
            assertThat(request.getAttribute(AuthInterceptor.USER_ID)).isEqualTo(7L);
            assertThat(MDC.get("userId")).isEqualTo("7");
            verify(authUseCase).authenticate("access", false);
        } finally {
            MDC.clear();
        }
    }

    @Test
    void phoneConfirmationAllowsDraftButStillAuthenticatesToken() {
        AuthUseCase authUseCase = mock(AuthUseCase.class);
        when(authUseCase.authenticate("access", true)).thenReturn(7L);
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/v1/auth/phone-verifications/confirm");
        request.addHeader("Authorization", "Bearer access");
        try {
            new AuthInterceptor(authUseCase).preHandle(request, new MockHttpServletResponse(), new Object());
            verify(authUseCase).authenticate("access", true);
        } finally {
            MDC.clear();
        }
    }

    @Test
    void authenticationFailureDoesNotRecordUserIdOrLoseRequestTrace() {
        AuthUseCase authUseCase = mock(AuthUseCase.class);
        BusinessException failure = BusinessException.of(ErrorCode.ACCESS_TOKEN_EXPIRED);
        when(authUseCase.authenticate("expired", false)).thenThrow(failure);
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/v1/me");
        request.addHeader("Authorization", "Bearer expired");
        MDC.put("traceId", "request-trace");
        try {
            AuthInterceptor authInterceptor = new AuthInterceptor(authUseCase);
            assertThatThrownBy(() -> authInterceptor.preHandle(request, new MockHttpServletResponse(), new Object()))
                    .isSameAs(failure);
            assertThat(MDC.get("userId")).isNull();
            assertThat(MDC.get("traceId")).isEqualTo("request-trace");
        } finally {
            MDC.clear();
        }
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {"   ", "Basic x", "Bearer", "bearer access"})
    void missingOrNonBearerAuthorizationIsRejectedBeforeAuthentication(String authorization) {
        AuthUseCase authUseCase = mock(AuthUseCase.class);
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/v1/me");
        if (authorization != null) {
            request.addHeader("Authorization", authorization);
        }
        try {
            AuthInterceptor authInterceptor = new AuthInterceptor(authUseCase);
            assertThatThrownBy(() -> authInterceptor.preHandle(request, new MockHttpServletResponse(), new Object()))
                    .isInstanceOf(BusinessException.class)
                    .extracting("errorCode")
                    .isEqualTo(ErrorCode.ACCESS_TOKEN_MISSING);
            verifyNoInteractions(authUseCase);
            assertThat(request.getAttribute(AuthInterceptor.USER_ID)).isNull();
            assertThat(MDC.get("userId")).isNull();
        } finally {
            MDC.clear();
        }
    }

    @Test
    void preflightDoesNotCallAuthenticationUseCase() {
        AuthUseCase authUseCase = mock(AuthUseCase.class);
        assertThat(new AuthInterceptor(authUseCase)
                        .preHandle(
                                new MockHttpServletRequest("OPTIONS", "/v1/me"),
                                new MockHttpServletResponse(),
                                new Object()))
                .isTrue();
        verifyNoInteractions(authUseCase);
    }

    @Test
    void staticResourceHandlerDoesNotCallAuthenticationUseCase() {
        AuthUseCase authUseCase = mock(AuthUseCase.class);
        assertThat(new AuthInterceptor(authUseCase)
                        .preHandle(
                                new MockHttpServletRequest("GET", "/favicon.svg"),
                                new MockHttpServletResponse(),
                                new ResourceHttpRequestHandler()))
                .isTrue();
        verifyNoInteractions(authUseCase);
    }
}
