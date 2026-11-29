package com.landy.core.auth.implementation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.util.Date;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.slf4j.MDC;
import org.springframework.context.ApplicationEventPublisher;

import com.landy.core.auth.application.dto.RefreshTokenRotationStatus;
import com.landy.core.auth.domain.event.UserLoggedInEvent;
import com.landy.core.auth.domain.type.TokenType;
import com.landy.core.auth.infra.jwt.JwtUtils;
import com.landy.core.global.logging.LogContext;
import com.landy.usecases.auth.application.dto.RefreshCommand;
import com.landy.usecases.auth.application.dto.TokenPair;
import com.landy.usecases.global.exception.BusinessException;
import com.landy.usecases.global.exception.ErrorCode;

@ExtendWith(MockitoExtension.class)
class LoginTokenIssuerTest {

    @Mock
    private RefreshTokenStore refreshTokenStore;

    @Mock
    private JwtUtils jwtUtils;

    @Mock
    private ApplicationEventPublisher eventPublisher;

    private LoginTokenIssuer loginTokenIssuer;

    @org.junit.jupiter.api.BeforeEach
    void wireSteps() {
        loginTokenIssuer = new LoginTokenIssuer(
                refreshTokenStore, new com.landy.core.auth.implementation.JwtTokenCodec(jwtUtils), eventPublisher);
    }

    @org.junit.jupiter.api.AfterEach
    void clearLogContext() {
        MDC.clear();
    }

    @Test
    @DisplayName("userId로 access·refresh 토큰을 발급하고 refresh 토큰을 저장한다")
    void issue_issuesTokensAndStoresRefreshToken() {
        Date refreshExpiresAt = new Date();
        when(jwtUtils.getAccessToken(any())).thenReturn("access");
        when(jwtUtils.getRefreshToken(any())).thenReturn("refresh");
        when(jwtUtils.getExpiration("refresh")).thenReturn(refreshExpiresAt);

        TokenPair res = loginTokenIssuer.issue(1L);

        assertThat(res.accessToken()).isEqualTo("access");
        assertThat(res.refreshToken()).isEqualTo("refresh");
        verify(refreshTokenStore).save("refresh", 1L, refreshExpiresAt);
        verify(eventPublisher).publishEvent(new UserLoggedInEvent(1L));
    }

    @Test
    void failedTokenStorageDoesNotPublishLogin() {
        Date refreshExpiresAt = new Date();
        when(jwtUtils.getAccessToken(any())).thenReturn("access");
        when(jwtUtils.getRefreshToken(any())).thenReturn("refresh");
        when(jwtUtils.getExpiration("refresh")).thenReturn(refreshExpiresAt);
        doThrow(new IllegalStateException("storage failed"))
                .when(refreshTokenStore)
                .save("refresh", 1L, refreshExpiresAt);

        assertThatThrownBy(() -> loginTokenIssuer.issue(1L)).isInstanceOf(IllegalStateException.class);

        verifyNoInteractions(eventPublisher);
    }

    @Test
    @DisplayName("refresh 토큰을 회전하면 기존 토큰을 폐기하고 새 refresh 토큰을 저장한다")
    void rotate_replacesStoredRefreshToken() {
        Date refreshExpiresAt = new Date();
        when(jwtUtils.getAccessToken(any())).thenReturn("new-access");
        when(jwtUtils.getRefreshToken(any())).thenReturn("new-refresh");
        when(jwtUtils.getExpiration("new-refresh")).thenReturn(refreshExpiresAt);
        when(jwtUtils.parseUserId("old-refresh", TokenType.REFRESH)).thenReturn(1L);
        when(refreshTokenStore.rotate("old-refresh", 1L, "new-refresh", refreshExpiresAt))
                .thenReturn(RefreshTokenRotationStatus.ROTATED);

        TokenPair res = loginTokenIssuer.rotate(new RefreshCommand("old-refresh"));

        assertThat(res.accessToken()).isEqualTo("new-access");
        assertThat(res.refreshToken()).isEqualTo("new-refresh");
        assertThat(MDC.get(LogContext.USER_ID)).isEqualTo("1");
        verify(refreshTokenStore).rotate("old-refresh", 1L, "new-refresh", refreshExpiresAt);
        verifyNoInteractions(eventPublisher);
    }

    @Test
    @DisplayName("이력이 전혀 없는 refresh 토큰도 NOT_FOUND로 거절한다")
    void rotate_unknownToken_throwsNotFound() {
        Date refreshExpiresAt = new Date();
        when(jwtUtils.getAccessToken(any())).thenReturn("new-access");
        when(jwtUtils.getRefreshToken(any())).thenReturn("new-refresh");
        when(jwtUtils.getExpiration("new-refresh")).thenReturn(refreshExpiresAt);
        when(jwtUtils.parseUserId("unknown-refresh", TokenType.REFRESH)).thenReturn(1L);
        when(refreshTokenStore.rotate("unknown-refresh", 1L, "new-refresh", refreshExpiresAt))
                .thenReturn(RefreshTokenRotationStatus.NOT_FOUND);

        assertThatThrownBy(() -> loginTokenIssuer.rotate(new RefreshCommand("unknown-refresh")))
                .isInstanceOf(BusinessException.class)
                .extracting(e -> ((BusinessException) e).getErrorCode())
                .isEqualTo(ErrorCode.REFRESH_TOKEN_NOT_FOUND);
    }

    @Test
    @DisplayName("활성 refresh 토큰의 사용자가 사라졌으면 USER_NOT_FOUND를 유지한다")
    void rotate_deletedUser_throwsUserNotFound() {
        Date refreshExpiresAt = new Date();
        when(jwtUtils.getAccessToken(any())).thenReturn("new-access");
        when(jwtUtils.getRefreshToken(any())).thenReturn("new-refresh");
        when(jwtUtils.getExpiration("new-refresh")).thenReturn(refreshExpiresAt);
        when(jwtUtils.parseUserId("orphan", TokenType.REFRESH)).thenReturn(99L);
        when(refreshTokenStore.rotate("orphan", 99L, "new-refresh", refreshExpiresAt))
                .thenReturn(RefreshTokenRotationStatus.USER_NOT_FOUND);

        assertThatThrownBy(() -> loginTokenIssuer.rotate(new RefreshCommand("orphan")))
                .isInstanceOf(BusinessException.class)
                .extracting(e -> ((BusinessException) e).getErrorCode())
                .isEqualTo(ErrorCode.USER_NOT_FOUND);
    }

    @Test
    void rejectedRefreshTokenDoesNotSetUserContextOrReachStorage() {
        BusinessException expiredToken = BusinessException.of(ErrorCode.REFRESH_TOKEN_EXPIRED);
        when(jwtUtils.parseUserId("expired-refresh", TokenType.REFRESH)).thenThrow(expiredToken);

        assertThatThrownBy(() -> loginTokenIssuer.rotate(new RefreshCommand("expired-refresh")))
                .isSameAs(expiredToken);

        assertThat(MDC.get(LogContext.USER_ID)).isNull();
        verifyNoInteractions(refreshTokenStore, eventPublisher);
    }
}
