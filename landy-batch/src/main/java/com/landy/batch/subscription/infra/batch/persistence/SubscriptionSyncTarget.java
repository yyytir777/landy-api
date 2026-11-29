package com.landy.batch.subscription.infra.batch.persistence;

import java.time.Instant;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import org.hibernate.annotations.Immutable;

import lombok.AccessLevel;
import lombok.NoArgsConstructor;

import com.landy.core.global.entity.BaseEntity;
import com.landy.core.subscription.domain.type.SubscriptionEnvironment;
import com.landy.core.subscription.domain.type.SubscriptionSyncState;

/** 배치의 신선도·재시도 대상 선정 전용 읽기 매핑이다. queue 전이와 claim은 core가 소유한다. */
@Entity(name = "SubscriptionSyncTarget")
@Table(name = "subscription_sync_requests")
@Immutable
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class SubscriptionSyncTarget extends BaseEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "subscription_sync_request_id")
    private Long subscriptionSyncRequestId;

    @Column(name = "user_id", nullable = false, insertable = false, updatable = false)
    private Long userId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 16, insertable = false, updatable = false)
    private SubscriptionEnvironment environment;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 16, insertable = false, updatable = false)
    private SubscriptionSyncState state;

    @Column(name = "next_attempt_at", nullable = false, insertable = false, updatable = false)
    private Instant nextAttemptAt;

    @Column(name = "lease_until", insertable = false, updatable = false)
    private Instant leaseUntil;

    @Column(name = "last_success_at", insertable = false, updatable = false)
    private Instant lastSuccessAt;
}
