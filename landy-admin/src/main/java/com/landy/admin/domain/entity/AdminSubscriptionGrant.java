package com.landy.admin.domain.entity;

import java.time.Instant;
import java.util.Objects;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

import com.landy.admin.domain.type.AdminSubscriptionGrantActor;
import com.landy.admin.global.entity.AdminBaseEntity;

/**
 * 서버가 부여한 Pro의 생성 값과 회수 감사를 소유한다. 연장·영구 전환은 새 행을 만들며 기존 발급 값을 수정하지 않는다.
 * 스토어 동기화는 이 테이블을 쓰지 않는다.
 */
@Entity(name = "AdminSubscriptionGrant")
@Table(name = "subscription_grants")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class AdminSubscriptionGrant extends AdminBaseEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "subscription_grant_id")
    private Long subscriptionGrantId;

    @Column(name = "user_id", nullable = false, updatable = false)
    private Long userId;

    @Column(name = "entitlement_key", nullable = false, length = 32, updatable = false)
    private String entitlementKey;

    @Column(name = "starts_at", nullable = false, updatable = false)
    private Instant startsAt;

    @Column(name = "expires_at", updatable = false)
    private Instant expiresAt;

    @Column(name = "permanent", nullable = false, updatable = false)
    private boolean permanent;

    @Enumerated(EnumType.STRING)
    @Column(name = "created_by_kind", nullable = false, length = 32, updatable = false)
    private AdminSubscriptionGrantActor createdByKind;

    @Column(name = "created_by_admin_id", updatable = false)
    private Long createdByAdminId;

    @Column(name = "created_by_operator", length = 255, updatable = false)
    private String createdByOperator;

    @Column(name = "reason", nullable = false, length = 500, updatable = false)
    private String reason;

    @Column(name = "request_key", nullable = false, length = 128, updatable = false)
    private String requestKey;

    @Column(name = "revoked_at")
    private Instant revokedAt;

    @Column(name = "revoked_by_admin_id")
    private Long revokedByAdminId;

    @Column(name = "revoke_reason", length = 500)
    private String revokeReason;

    public static AdminSubscriptionGrant byAdmin(
            Long userId,
            Long adminId,
            Instant startsAt,
            Instant expiresAt,
            boolean permanent,
            String reason,
            String requestKey) {
        Objects.requireNonNull(userId, "userId");
        Objects.requireNonNull(adminId, "adminId");
        Objects.requireNonNull(startsAt, "startsAt");
        if (permanent != (expiresAt == null) || (!permanent && !expiresAt.isAfter(startsAt))) {
            throw new IllegalArgumentException("기간제는 시작 이후 만료, 영구는 만료 없음이어야 합니다.");
        }
        AdminSubscriptionGrant grant = new AdminSubscriptionGrant();
        grant.userId = userId;
        grant.entitlementKey = "PRO";
        grant.startsAt = startsAt;
        grant.expiresAt = expiresAt;
        grant.permanent = permanent;
        grant.createdByKind = AdminSubscriptionGrantActor.ADMIN;
        grant.createdByAdminId = adminId;
        grant.reason = requireText(reason, 500);
        grant.requestKey = requireText(requestKey, 128);
        return grant;
    }

    /** 요청 재전송은 최초 발급 값과 행위자가 같아야 한다. 서버가 정한 startsAt는 재전송 비교에서 제외한다. */
    public boolean matchesAdminRequest(Long adminId, Instant expiresAt, boolean permanent, String reason) {
        return createdByKind == AdminSubscriptionGrantActor.ADMIN
                && Objects.equals(createdByAdminId, adminId)
                && this.permanent == permanent
                && Objects.equals(this.expiresAt, expiresAt)
                && Objects.equals(this.reason, reason.trim());
    }

    /** 이미 회수된 행을 다시 회수해도 최초 회수의 행위자·사유·시각을 덮지 않는다. */
    public void revokeByAdmin(Long adminId, String reason, Instant now) {
        if (revokedAt != null) return;
        this.revokedAt = Objects.requireNonNull(now, "now");
        this.revokedByAdminId = Objects.requireNonNull(adminId, "adminId");
        this.revokeReason = requireText(reason, 500);
    }

    public boolean isActiveAt(Instant now) {
        return "PRO".equals(entitlementKey)
                && !isDeleted()
                && revokedAt == null
                && !startsAt.isAfter(now)
                && (permanent || (expiresAt != null && now.isBefore(expiresAt)));
    }

    private static String requireText(String value, int limit) {
        if (value == null || value.isBlank() || value.trim().length() > limit) {
            throw new IllegalArgumentException("필수 값의 길이가 올바르지 않습니다.");
        }
        return value.trim();
    }
}
