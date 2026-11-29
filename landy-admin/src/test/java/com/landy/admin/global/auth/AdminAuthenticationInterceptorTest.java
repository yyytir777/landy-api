package com.landy.admin.global.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.lang.reflect.Method;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.util.Optional;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;
import org.springframework.http.HttpHeaders;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.resource.ResourceHttpRequestHandler;

import com.landy.admin.domain.type.AdminUserStatus;
import com.landy.admin.domain.type.UserRole;
import com.landy.admin.global.exception.AdminErrorCode;
import com.landy.admin.global.exception.AdminException;
import com.landy.admin.infra.persistence.AdminUserAccountRepository;
import com.landy.admin.infra.persistence.AdminUserAccountRepository.ActiveAccess;
import com.landy.admin.presentation.AdminUserController;

/** 관리자 인증 판정 순서와 실행 문맥(MDC userId)을 남기는 시점, 적용 범위를 고정한다. */
class AdminAuthenticationInterceptorTest {

    private static final Clock CLOCK = Clock.fixed(Instant.parse("2026-10-01T00:00:00Z"), ZoneId.of("Asia/Seoul"));

    private final AdminJwtCodec jwtCodec =
            new AdminJwtCodec(new AdminJwtProperties("asdfarqwfnvlqbviqhfilkasfljwalhbv", 600_000, 30_000_000), CLOCK);
    private final AdminUserAccountRepository accounts = mock(AdminUserAccountRepository.class);
    private final AdminAuthenticationInterceptor interceptor = new AdminAuthenticationInterceptor(jwtCodec, accounts);

    @AfterEach
    void clearContext() {
        MDC.clear();
    }

    @Test
    void missingBearerFailsBeforeTokenVerificationOrUserLookup() {
        assertRejected(interceptor, adminRequest(null), AdminErrorCode.ACCESS_TOKEN_MISSING);
        assertRejected(interceptor, adminRequest("bearer x"), AdminErrorCode.ACCESS_TOKEN_MISSING);
        verifyNoInteractions(accounts);
    }

    @Test
    void deletedOrDraftUsersAreRejectedWithoutUserContext() {
        when(accounts.findActiveAccess(7L)).thenReturn(Optional.empty());
        assertRejected(interceptor, adminRequest(bearer(7L)), AdminErrorCode.USER_NOT_FOUND);
        assertThat(MDC.get("userId")).isNull();

        when(accounts.findActiveAccess(8L)).thenReturn(Optional.of(access(AdminUserStatus.DRAFT, UserRole.ADMIN)));
        assertRejected(interceptor, adminRequest(bearer(8L)), AdminErrorCode.PHONE_VERIFICATION_REQUIRED);
        assertThat(MDC.get("userId")).isNull();
    }

    @Test
    void forbiddenUserIsRecordedInTheContextBeforeTheRoleCheck() {
        when(accounts.findActiveAccess(9L)).thenReturn(Optional.of(access(AdminUserStatus.VERIFIED, UserRole.USER)));

        assertRejected(interceptor, adminRequest(bearer(9L)), AdminErrorCode.ADMIN_FORBIDDEN);

        assertThat(MDC.get("userId")).isEqualTo("9");
    }

    @Test
    void adminIsAuthenticatedOnlyUnderTheAdminAttribute() throws Exception {
        when(accounts.findActiveAccess(10L)).thenReturn(Optional.of(access(AdminUserStatus.ONBOARDED, UserRole.ADMIN)));
        MockHttpServletRequest request = adminRequest(bearer(10L));

        assertThat(interceptor.preHandle(request, new MockHttpServletResponse(), adminHandler()))
                .isTrue();

        assertThat(request.getAttribute(AdminRequestAttributes.ADMIN_USER_ID)).isEqualTo(10L);
        // 사용자 API 인증과 같은 이름("userId")은 남기지 않아 사용자 API 인증 인자가 관리자 인증 결과를 읽지 못한다.
        assertThat(request.getAttribute("userId")).isNull();
        assertThat(MDC.get("userId")).isEqualTo("10");
    }

    @Test
    void adminHandlerIsProtectedEvenWhenServedOutsideTheAdminPath() {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/v1/elsewhere");

        assertRejected(interceptor, request, adminHandler(), AdminErrorCode.ACCESS_TOKEN_MISSING);
    }

    @Test
    void adminPathIsProtectedForAnyHandlerAndOtherPathsAreLeftAlone() throws Exception {
        assertRejected(
                interceptor,
                new MockHttpServletRequest("GET", "/v1/admin;x/users"),
                new Object(),
                AdminErrorCode.ACCESS_TOKEN_MISSING);
        assertThat(interceptor.preHandle(
                        new MockHttpServletRequest("GET", "/v1/me"), new MockHttpServletResponse(), userHandler()))
                .isTrue();
        verifyNoInteractions(accounts);
    }

    @Test
    void resourceHandlerAndPreflightAreNotAuthenticated() throws Exception {
        assertThat(interceptor.preHandle(
                        new MockHttpServletRequest("GET", "/v1/admin/no-such"),
                        new MockHttpServletResponse(),
                        new ResourceHttpRequestHandler()))
                .isTrue();
        assertThat(interceptor.preHandle(
                        new MockHttpServletRequest("OPTIONS", "/v1/admin/users"),
                        new MockHttpServletResponse(),
                        adminHandler()))
                .isTrue();
        verifyNoInteractions(accounts);
    }

    private static ActiveAccess access(AdminUserStatus status, UserRole role) {
        return new ActiveAccess() {
            @Override
            public AdminUserStatus getUserStatus() {
                return status;
            }

            @Override
            public UserRole getRole() {
                return role;
            }
        };
    }

    private String bearer(long userId) {
        return "Bearer " + jwtCodec.issue(userId).accessToken();
    }

    private static MockHttpServletRequest adminRequest(String authorization) {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/v1/admin/users");
        if (authorization != null) {
            request.addHeader(HttpHeaders.AUTHORIZATION, authorization);
        }
        return request;
    }

    private void assertRejected(
            AdminAuthenticationInterceptor target, MockHttpServletRequest request, AdminErrorCode expected) {
        assertRejected(target, request, adminHandler(), expected);
    }

    private static void assertRejected(
            AdminAuthenticationInterceptor target,
            MockHttpServletRequest request,
            Object handler,
            AdminErrorCode expected) {
        assertThatThrownBy(() -> target.preHandle(request, new MockHttpServletResponse(), handler))
                .isInstanceOf(AdminException.class)
                .extracting("errorCode")
                .isEqualTo(expected);
    }

    private static HandlerMethod adminHandler() {
        Method method = AdminUserController.class.getDeclaredMethods()[0];
        return new HandlerMethod(mock(AdminUserController.class), method);
    }

    private static HandlerMethod userHandler() {
        try {
            return new HandlerMethod(new Object(), Object.class.getDeclaredMethod("toString"));
        } catch (NoSuchMethodException e) {
            throw new IllegalStateException(e);
        }
    }
}
