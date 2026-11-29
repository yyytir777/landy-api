package com.landy.core.subscription.domain.entity;

import java.time.Instant;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import org.hibernate.annotations.Immutable;

import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

import com.landy.core.global.entity.BaseEntity;

/** 사용자 경로는 관리자·DB가 발급한 혜택 필드만 읽는다. 운영 변경과 사유는 관리자 매핑이 소유한다. */
@Entity
@Table(name = "subscription_grants")
@Immutable
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class SubscriptionGrant extends BaseEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "subscription_grant_id")
    private Long subscriptionGrantId;

    @Column(name = "user_id", nullable = false)
    private Long userId;

    @Column(name = "entitlement_key", nullable = false, length = 32)
    private String entitlementKey;

    @Column(name = "starts_at", nullable = false)
    private Instant startsAt;

    @Column(name = "expires_at")
    private Instant expiresAt;

    @Column(name = "permanent", nullable = false)
    private boolean permanent;

    @Column(name = "revoked_at")
    private Instant revokedAt;

    public boolean grantsAccessAt(Instant now) {
        return !isDeleted()
                && "PRO".equals(entitlementKey)
                && revokedAt == null
                && !startsAt.isAfter(now)
                && (permanent || expiresAt != null && now.isBefore(expiresAt));
    }
}
