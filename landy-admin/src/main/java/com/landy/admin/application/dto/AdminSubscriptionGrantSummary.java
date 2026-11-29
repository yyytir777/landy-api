package com.landy.admin.application.dto;

import java.time.Instant;
import java.time.LocalDateTime;

import com.landy.admin.domain.entity.AdminSubscriptionGrant;
import com.landy.admin.domain.type.AdminSubscriptionGrantActor;

/** 생성 값과 최초 회수 감사 이력, 현재 유효 여부를 함께 보여 준다. */
public record AdminSubscriptionGrantSummary(
        Long grantId,
        String entitlementKey,
        Instant startsAt,
        Instant expiresAt,
        boolean permanent,
        boolean active,
        AdminSubscriptionGrantActor createdByKind,
        Long createdByAdminId,
        String createdByOperator,
        String reason,
        String requestKey,
        Instant revokedAt,
        Long revokedByAdminId,
        String revokeReason,
        LocalDateTime createdAt,
        LocalDateTime deletedAt) {

    public static AdminSubscriptionGrantSummary from(AdminSubscriptionGrant grant, Instant now) {

        return new AdminSubscriptionGrantSummary(
                grant.getSubscriptionGrantId(),
                grant.getEntitlementKey(),
                grant.getStartsAt(),
                grant.getExpiresAt(),
                grant.isPermanent(),
                grant.isActiveAt(now),
                grant.getCreatedByKind(),
                grant.getCreatedByAdminId(),
                grant.getCreatedByOperator(),
                grant.getReason(),
                grant.getRequestKey(),
                grant.getRevokedAt(),
                grant.getRevokedByAdminId(),
                grant.getRevokeReason(),
                grant.getCreatedAt(),
                grant.getDeletedAt());
    }
}
