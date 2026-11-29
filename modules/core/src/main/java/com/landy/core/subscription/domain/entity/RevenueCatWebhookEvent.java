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
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;

import com.landy.core.global.entity.BaseEntity;
import com.landy.core.subscription.domain.type.SubscriptionEnvironment;

@Entity
@Table(
        name = "revenuecat_webhook_events",
        uniqueConstraints = @UniqueConstraint(columnNames = {"project_id", "event_id"}))
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class RevenueCatWebhookEvent extends BaseEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "revenuecat_webhook_event_id")
    private Long revenuecatWebhookEventId;

    @Column(name = "project_id", nullable = false, length = 255)
    private String projectId;

    @Column(name = "event_id", nullable = false, length = 255)
    private String eventId;

    @Enumerated(EnumType.STRING)
    @Column(name = "environment", nullable = false, length = 16)
    private SubscriptionEnvironment environment;

    @Column(name = "app_id", length = 255)
    private String appId;

    @Column(name = "event_type", nullable = false, length = 64)
    private String eventType;

    @Column(name = "payload_hash", nullable = false, length = 64)
    private String payloadHash;

    @Column(name = "raw_payload", columnDefinition = "text")
    private String rawPayload;

    @Column(name = "target_user_ids", nullable = false, length = 2048)
    private String targetUserIds;

    @Column(name = "state", nullable = false, length = 16)
    private String state;

    @Column(name = "last_error_code", length = 64)
    private String lastErrorCode;

    @Builder
    private RevenueCatWebhookEvent(
            String projectId,
            String eventId,
            SubscriptionEnvironment environment,
            String appId,
            String eventType,
            String payloadHash,
            String rawPayload,
            String targetUserIds,
            String state) {
        this.projectId = projectId;
        this.eventId = eventId;
        this.environment = environment;
        this.appId = appId;
        this.eventType = eventType;
        this.payloadHash = payloadHash;
        this.rawPayload = rawPayload;
        this.targetUserIds = targetUserIds;
        this.state = state;
    }

    public void markConflict(String code) {
        state = "CONFLICT";
        lastErrorCode = code;
    }

    public void removePayload() {
        rawPayload = null;
    }
}
