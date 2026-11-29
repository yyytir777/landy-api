package com.landy.core.subscription.domain.entity;

import java.time.Duration;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;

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

/** member_user_ids는 정렬한 Long ID의 CSV이며 원문 삭제 뒤에도 이전 작업을 복구할 수 있다. */
@Entity
@Table(
        name = "subscription_ownership_operations",
        uniqueConstraints = @UniqueConstraint(columnNames = {"environment", "dedup_key"}))
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class SubscriptionOwnershipOperation extends BaseEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "subscription_ownership_operation_id")
    private Long subscriptionOwnershipOperationId;

    @Enumerated(EnumType.STRING)
    @Column(name = "environment", nullable = false, length = 16)
    private SubscriptionEnvironment environment;

    @Column(name = "dedup_key", nullable = false, length = 255)
    private String dedupKey;

    @Column(name = "member_user_ids", nullable = false, length = 2048)
    private String memberUserIds;

    @Column(name = "source_webhook_event_id")
    private Long sourceWebhookEventId;

    @Column(name = "state", nullable = false, length = 16)
    private String state;

    @Column(name = "claim_token")
    private UUID claimToken;

    @Column(name = "lease_until")
    private Instant leaseUntil;

    @Column(name = "next_attempt_at", nullable = false)
    private Instant nextAttemptAt;

    @Column(name = "attempts", nullable = false)
    private int attempts;

    @Column(name = "last_error_code", length = 64)
    private String lastErrorCode;

    @Column(name = "owner_result", columnDefinition = "text")
    private String ownerResult;

    public static SubscriptionOwnershipOperation pending(
            SubscriptionEnvironment environment, String dedupKey, List<Long> members, Long eventId, Instant now) {
        SubscriptionOwnershipOperation operation = new SubscriptionOwnershipOperation();
        operation.environment = environment;
        operation.dedupKey = dedupKey;
        operation.memberUserIds = members.stream()
                .distinct()
                .sorted()
                .map(String::valueOf)
                .collect(java.util.stream.Collectors.joining(","));
        operation.sourceWebhookEventId = eventId;
        operation.state = "PENDING";
        operation.nextAttemptAt = now;
        return operation;
    }

    public List<Long> members() {
        return Arrays.stream(memberUserIds.split(",")).map(Long::valueOf).toList();
    }

    public boolean canClaim(Instant now) {
        return ("PENDING".equals(state) || "RETRY".equals(state)) && !now.isBefore(nextAttemptAt)
                || "PROCESSING".equals(state) && leaseUntil != null && !now.isBefore(leaseUntil);
    }

    public void claim(UUID token, Instant now, Duration lease) {
        state = "PROCESSING";
        claimToken = token;
        leaseUntil = now.plus(lease);
    }

    public boolean ownsClaim(UUID token, Instant now) {
        return "PROCESSING".equals(state) && token.equals(claimToken) && leaseUntil != null && now.isBefore(leaseUntil);
    }

    public void complete(UUID token, Instant now, String result) {
        if (!ownsClaim(token, now)) return;
        state = "SUCCEEDED";
        ownerResult = result;
        lastErrorCode = null;
        claimToken = null;
        leaseUntil = null;
    }

    public void fail(UUID token, Instant now, String code, Instant retryAt, int maxAttempts) {
        if (!ownsClaim(token, now)) return;
        attempts++;
        state = attempts >= maxAttempts ? "DEAD" : "RETRY";
        lastErrorCode = code;
        nextAttemptAt = retryAt;
        claimToken = null;
        leaseUntil = null;
    }

    public void conflict(UUID token, Instant now, String code) {
        if (!ownsClaim(token, now)) return;
        state = "CONFLICT";
        lastErrorCode = code;
        claimToken = null;
        leaseUntil = null;
    }

    public void reopen(Instant now) {
        if ("PROCESSING".equals(state) || "SUCCEEDED".equals(state) || "STOPPED".equals(state)) return;
        state = "PENDING";
        nextAttemptAt = now;
        attempts = 0;
    }

    public void stop() {
        state = "STOPPED";
        claimToken = null;
        leaseUntil = null;
    }
}
