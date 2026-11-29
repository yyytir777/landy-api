package com.landy.core.auth.implementation;

import java.util.Date;

import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import lombok.RequiredArgsConstructor;

import com.landy.core.auth.application.dto.RefreshTokenRotationStatus;
import com.landy.core.auth.domain.event.UserLoggedInEvent;
import com.landy.core.auth.domain.type.TokenType;
import com.landy.core.global.logging.LogContext;
import com.landy.usecases.auth.application.dto.RefreshCommand;
import com.landy.usecases.auth.application.dto.TokenPair;
import com.landy.usecases.global.exception.BusinessException;
import com.landy.usecases.global.exception.ErrorCode;

/**
 * 검증된 유저의 access 토큰과 refresh 토큰을 발급한다.
 */
@Component
@RequiredArgsConstructor
public class LoginTokenIssuer {

    private final RefreshTokenStore refreshTokenStore;
    private final JwtTokenCodec jwtTokenCodec;
    private final ApplicationEventPublisher applicationEventPublisher;

    /** 호출자 트랜잭션 유무와 관계없이 토큰 저장이 커밋된 로그인만 후속 처리에 알린다. */
    @Transactional
    public TokenPair issue(Long userId) {
        TokenPair issuedTokens = jwtTokenCodec.issue(userId);

        Date refreshTokenExpiresAt = jwtTokenCodec.expiresAt(issuedTokens.refreshToken());
        refreshTokenStore.save(issuedTokens.refreshToken(), userId, refreshTokenExpiresAt);
        UserLoggedInEvent event = new UserLoggedInEvent(userId);
        applicationEventPublisher.publishEvent(event);

        return issuedTokens;
    }

    /**
     * 전화번호 인증을 이어갈 때 refresh token 저장 없이 임시 접근 토큰만 발급한다.
     */
    public String issueAccessToken(Long userId) {
        return jwtTokenCodec.issueAccessToken(userId);
    }

    /** 서명 검증 이후에만 로그의 사용자 문맥을 기록하고 저장소의 회전 결과를 해석한다. */
    public TokenPair rotate(RefreshCommand command) {
        String refreshToken = command.refreshToken();
        Long tokenUserId = jwtTokenCodec.parseUserId(refreshToken, TokenType.REFRESH);
        LogContext.putUserId(tokenUserId);
        return rotate(refreshToken, tokenUserId);
    }

    /**
     * 새 토큰 쌍을 준비하고 저장소의 원자적 회전 결과를 해석한다. 저장된 사용자나 기존 토큰이 유효하지 않으면 새 세션을 반환하지 않는다.
     */
    public TokenPair rotate(String oldRefreshToken, Long userId) {
        TokenPair issuedTokens = jwtTokenCodec.issue(userId);

        Date refreshTokenExpiresAt = jwtTokenCodec.expiresAt(issuedTokens.refreshToken());
        RefreshTokenRotationStatus rotationStatus =
                refreshTokenStore.rotate(oldRefreshToken, userId, issuedTokens.refreshToken(), refreshTokenExpiresAt);
        if (rotationStatus == RefreshTokenRotationStatus.USER_NOT_FOUND) {
            throw BusinessException.of(ErrorCode.USER_NOT_FOUND);
        }
        if (rotationStatus != RefreshTokenRotationStatus.ROTATED) {
            // 이미 회전됐거나 저장소에 없는 token은 기존 NOT_FOUND 계약을 유지한다.
            throw BusinessException.of(ErrorCode.REFRESH_TOKEN_NOT_FOUND);
        }

        return issuedTokens;
    }
}
