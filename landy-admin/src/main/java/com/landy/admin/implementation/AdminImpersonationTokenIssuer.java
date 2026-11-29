package com.landy.admin.implementation;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;

import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Component;

import lombok.RequiredArgsConstructor;

import com.landy.admin.global.auth.AdminIssuedTokens;
import com.landy.admin.global.auth.AdminJwtCodec;
import com.landy.admin.global.config.AdminClockConfig;
import com.landy.admin.global.exception.AdminErrorCode;
import com.landy.admin.global.exception.AdminException;
import com.landy.admin.infra.persistence.AdminRefreshTokenRepository;
import com.landy.admin.infra.persistence.AdminUserAccountRepository;

/**
 * 대리 로그인으로 대상 사용자의 실제 access·refresh 토큰을 발급하고, refresh 토큰을 사용자 API가 회전·로그아웃할 수 있게 저장한다.
 * 호출자 쓰기 트랜잭션 안에서 실행한다.
 *
 * <p>저장은 사용자 로그인 발급과 같다: 서명된 {@code exp}를 Seoul 시각으로 바꾼 만료 시각, 이미 만료된 토큰은 저장하지 않음, 활성
 * 사용자 행을 먼저 잠근 뒤 토큰 upsert. 사용자 로그인과 달리 로그인 이벤트는 남기지 않는다. 대리 로그인은 사용자의 실제 로그인이
 * 아니므로 분석의 로그인·임차인 수 동기화를 일으키지 않는다.
 */
@Component
@RequiredArgsConstructor
public class AdminImpersonationTokenIssuer {

    private final AdminJwtCodec adminJwtCodec;
    private final AdminUserAccountRepository accounts;
    private final AdminRefreshTokenRepository refreshTokens;

    @Qualifier(AdminClockConfig.ADMIN_CLOCK) private final Clock clock;

    /** 토큰 쌍을 발급하고 refresh 토큰을 저장한 뒤 돌려준다. 그 사이 사용자가 삭제됐으면 사용자 없음으로 실패한다. */
    public AdminIssuedTokens issue(Long userId) {
        AdminIssuedTokens issuedTokens = adminJwtCodec.issue(userId);
        saveRefreshToken(issuedTokens.refreshToken(), userId, issuedTokens.refreshTokenExpiresAt());
        return issuedTokens;
    }

    private void saveRefreshToken(String refreshToken, Long userId, Instant expiresAt) {
        LocalDateTime expiration = LocalDateTime.ofInstant(expiresAt, clock.getZone());
        if (!expiration.isAfter(LocalDateTime.ofInstant(clock.instant(), clock.getZone()))) {
            return;
        }
        // 사용자 경로의 발급·회전·로그아웃·탈퇴와 같은 user 행 잠금 순서로 직렬화한다.
        if (accounts.lockActive(userId).isEmpty()) {
            throw AdminException.of(AdminErrorCode.USER_NOT_FOUND);
        }
        // 같은 토큰 값이 다시 등록되면 소유자·만료 시각만 갱신해 활성 행 중복을 막는다.
        refreshTokens.upsertActiveToken(userId, refreshToken, expiration);
    }
}
