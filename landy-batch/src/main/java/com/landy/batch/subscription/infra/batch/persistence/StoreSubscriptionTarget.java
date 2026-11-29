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

/** 로컬에서 이미 만료된 구독도 재조회 대상에 포함하는 배치 전용 읽기 매핑이다. */
@Entity(name = "StoreSubscriptionTarget")
@Table(name = "store_subscriptions")
@Immutable
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class StoreSubscriptionTarget extends BaseEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "store_subscription_id")
    private Long storeSubscriptionId;

    @Column(name = "user_id", nullable = false, insertable = false, updatable = false)
    private Long userId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 16, insertable = false, updatable = false)
    private SubscriptionEnvironment environment;

    @Column(name = "gives_access", nullable = false, insertable = false, updatable = false)
    private boolean givesAccess;

    @Column(name = "access_end", insertable = false, updatable = false)
    private Instant accessEnd;

    @Column(name = "verified_access_until", insertable = false, updatable = false)
    private Instant verifiedAccessUntil;
}
