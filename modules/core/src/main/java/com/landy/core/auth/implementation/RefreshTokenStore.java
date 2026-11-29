package com.landy.core.auth.implementation;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.Date;

import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import lombok.RequiredArgsConstructor;

import com.landy.core.auth.application.dto.RefreshTokenRotationStatus;
import com.landy.core.auth.domain.entity.RefreshToken;
import com.landy.core.auth.infra.persistence.RefreshTokenRepository;
import com.landy.core.user.infra.persistence.UserRepository;
import com.landy.usecases.global.exception.BusinessException;
import com.landy.usecases.global.exception.ErrorCode;

@Component
@RequiredArgsConstructor
public class RefreshTokenStore {

    private final RefreshTokenRepository refreshTokenRepository;
    private final UserRepository userRepository;
    private final Clock clock;

    /**
     * 만료 전 토큰만 활성 사용자 잠금 안에서 등록한다. 동일 토큰은 중복 행 대신 소유자와 만료 시각을 갱신한다.
     */
    @Transactional
    public void save(String token, Long userId, Date expiresAt) {
        LocalDateTime expiration = toLocalDateTime(expiresAt);
        if (!expiration.isAfter(now())) {
            return;
        }

        // 로그인 발급도 회전·로그아웃·탈퇴와 같은 user 행 잠금 순서로 직렬화한다.
        if (userRepository.findActiveByUserIdForUpdate(userId).isEmpty()) {
            throw BusinessException.of(ErrorCode.USER_NOT_FOUND);
        }

        // 같은 token value가 다시 등록되면 소유자·만료 시각만 갱신해 활성 행 중복을 막는다.
        refreshTokenRepository.upsertActiveToken(userId, token, expiration);
    }

    /**
     * 사용자와 기존 토큰을 순서대로 잠가 기존 세션을 한 번만 새 토큰으로 교체한다. 만료 토큰 정리가 커밋되도록 실패도 상태값으로 반환한다.
     */
    @Transactional
    public RefreshTokenRotationStatus rotate(String oldToken, Long userId, String newToken, Date newExpiresAt) {
        LocalDateTime currentTime = now();
        LocalDateTime newExpiration = toLocalDateTime(newExpiresAt);
        if (!newExpiration.isAfter(currentTime)) {
            throw new IllegalArgumentException("new refresh token must expire in the future");
        }

        // soft-deleted 사용자도 행 자체는 잠가, 같은 사용자의 발급·회전·로그아웃·탈퇴를
        // 모두 user -> token 순서로 직렬화한다. token 상태를 확인한 뒤 기존 오류 의미를 결정한다.
        boolean activeUser = userRepository
                .findByUserIdForUpdate(userId)
                .filter(user -> !user.isDeleted())
                .isPresent();

        // active partial index로 대상 행을 잠근다. 동일 토큰으로 동시 갱신하면
        // 두 번째 SELECT FOR UPDATE는 첫 회전 커밋 후 deleted_at 조건을 재평가해 empty가 된다.
        RefreshToken activeToken =
                refreshTokenRepository.findActiveForUpdate(oldToken, userId).orElse(null);
        if (activeToken != null) {
            if (!activeToken.isActive(currentTime)) {
                activeToken.markDeleted(currentTime);
                return RefreshTokenRotationStatus.NOT_FOUND;
            }
            if (!activeUser) {
                return RefreshTokenRotationStatus.USER_NOT_FOUND;
            }

            activeToken.markDeleted(currentTime);
            refreshTokenRepository.upsertActiveToken(userId, newToken, newExpiration);
            return RefreshTokenRotationStatus.ROTATED;
        }

        // 동일 token의 동시 요청도 첫 회전만 성공한다. 뒤 요청은 NOT_FOUND만 반환하며,
        // 첫 요청의 replacement나 같은 사용자의 다른 활성 session은 폐기하지 않는다.
        return RefreshTokenRotationStatus.NOT_FOUND;
    }

    /**
     * 사용자 행을 먼저 잠근 뒤 모든 활성 refresh token을 비활성화해 발급·회전과 로그아웃의 순서를 맞춘다.
     */
    @Transactional
    public void deleteAllByUserId(Long userId) {
        userRepository.findActiveByUserIdForUpdate(userId);
        refreshTokenRepository.softDeleteAllByUserId(userId, now());
    }

    /**
     * 토큰 유효기간과 비활성화 시각을 같은 Clock 기준으로 계산한다.
     */
    private LocalDateTime now() {
        return LocalDateTime.ofInstant(Instant.now(clock), clock.getZone());
    }

    /**
     * JWT의 Date 만료값을 저장소가 사용하는 Clock 시간대의 날짜·시각으로 바꾼다.
     */
    private LocalDateTime toLocalDateTime(Date date) {
        return LocalDateTime.ofInstant(date.toInstant(), clock.getZone());
    }
}
