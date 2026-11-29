package com.landy.admin.implementation;

import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;

import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import lombok.RequiredArgsConstructor;

import com.landy.admin.application.dto.AdminSubscriptionGrantSummary;
import com.landy.admin.domain.entity.AdminSubscriptionGrant;
import com.landy.admin.global.config.AdminClockConfig;
import com.landy.admin.global.exception.AdminErrorCode;
import com.landy.admin.global.exception.AdminException;
import com.landy.admin.infra.persistence.AdminSubscriptionGrantRepository;
import com.landy.admin.infra.persistence.AdminUserAccountRepository;

/** 사용자 행 잠금 뒤 immutable grant 발급과 선택 회수를 원자적으로 수행한다. */
@Component
@RequiredArgsConstructor
public class AdminSubscriptionGrantWriter {

    private final AdminUserAccountRepository adminUserAccountRepository;
    private final AdminSubscriptionGrantRepository adminSubscriptionGrantRepository;

    @Qualifier(AdminClockConfig.ADMIN_CLOCK) private final Clock clock;

    /** 같은 사용자·키는 동일 payload에만 최초 발급 결과를 재사용한다. 회수된 grant를 재발급하지 않는다. */
    @Transactional
    public AdminSubscriptionGrantSummary grant(
            Long userId, Long adminId, boolean permanent, Instant expiresAt, String reason, String requestKey) {
        adminUserAccountRepository
                .lockActive(userId)
                .orElseThrow(() -> AdminException.of(AdminErrorCode.USER_NOT_FOUND));
        requireText(requestKey, 128, AdminErrorCode.INVALID_REQUEST);
        String normalizedReason = requireText(reason, 500, AdminErrorCode.SUBSCRIPTION_GRANT_INVALID);
        Instant normalizedExpiresAt = expiresAt == null ? null : expiresAt.truncatedTo(ChronoUnit.MICROS);
        Instant now = clock.instant().truncatedTo(ChronoUnit.MICROS);
        AdminSubscriptionGrant existing = adminSubscriptionGrantRepository
                .findByUserIdAndRequestKey(userId, requestKey.trim())
                .orElse(null);
        if (existing != null) {
            if (!existing.matchesAdminRequest(adminId, normalizedExpiresAt, permanent, normalizedReason)) {
                throw AdminException.of(AdminErrorCode.SUBSCRIPTION_IDEMPOTENCY_CONFLICT);
            }
            return AdminSubscriptionGrantSummary.from(existing, now);
        }
        AdminSubscriptionGrant grant;
        try {
            grant = AdminSubscriptionGrant.byAdmin(
                    userId, adminId, now, normalizedExpiresAt, permanent, normalizedReason, requestKey.trim());
        } catch (IllegalArgumentException exception) {
            throw AdminException.of(AdminErrorCode.SUBSCRIPTION_GRANT_INVALID, exception);
        }
        return AdminSubscriptionGrantSummary.from(adminSubscriptionGrantRepository.save(grant), now);
    }

    /** 사용자의 선택한 행 하나만 회수하며 다른 grant와 스토어 접근권은 유지한다. */
    @Transactional
    public AdminSubscriptionGrantSummary revoke(Long userId, Long grantId, Long adminId, String reason) {
        adminUserAccountRepository
                .lockActive(userId)
                .orElseThrow(() -> AdminException.of(AdminErrorCode.USER_NOT_FOUND));
        String normalizedReason = requireText(reason, 500, AdminErrorCode.SUBSCRIPTION_GRANT_INVALID);
        AdminSubscriptionGrant grant = adminSubscriptionGrantRepository
                .findByUserIdAndSubscriptionGrantIdAndDeletedAtIsNull(userId, grantId)
                .orElseThrow(() -> AdminException.of(AdminErrorCode.SUBSCRIPTION_GRANT_NOT_FOUND));
        // 부여와 같이 저장 정밀도(µs)로 맞춰 첫 응답과 이후 조회·재요청 응답의 회수 시각을 같게 한다.
        Instant now = clock.instant().truncatedTo(ChronoUnit.MICROS);
        grant.revokeByAdmin(adminId, normalizedReason, now);
        return AdminSubscriptionGrantSummary.from(grant, now);
    }

    private static String requireText(String value, int limit, AdminErrorCode errorCode) {
        if (value == null || value.isBlank() || value.trim().length() > limit) {
            throw AdminException.of(errorCode);
        }
        return value.trim();
    }
}
