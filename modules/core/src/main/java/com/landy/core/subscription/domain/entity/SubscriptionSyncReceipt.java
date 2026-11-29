package com.landy.core.subscription.domain.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;

import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

import com.landy.core.global.entity.BaseEntity;
import com.landy.core.subscription.domain.type.SubscriptionEnvironment;

@Entity
@Table(
        name = "subscription_sync_receipts",
        uniqueConstraints = @UniqueConstraint(columnNames = {"user_id", "environment", "request_key"}))
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class SubscriptionSyncReceipt extends BaseEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "subscription_sync_receipt_id")
    private Long subscriptionSyncReceiptId;

    @Column(name = "user_id", nullable = false)
    private Long userId;

    @Enumerated(EnumType.STRING)
    @Column(name = "environment", nullable = false, length = 16)
    private SubscriptionEnvironment environment;

    @Column(name = "request_key", nullable = false, length = 128)
    private String requestKey;

    @Column(name = "requested_generation", nullable = false)
    private long requestedGeneration;

    public SubscriptionSyncReceipt(Long userId, SubscriptionEnvironment environment, String key, long generation) {
        this.userId = userId;
        this.environment = environment;
        this.requestKey = key;
        this.requestedGeneration = generation;
    }
}
