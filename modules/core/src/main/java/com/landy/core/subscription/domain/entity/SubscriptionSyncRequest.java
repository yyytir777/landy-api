package com.landy.core.subscription.domain.entity;

import java.time.Duration;
import java.time.Instant;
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
import com.landy.core.subscription.domain.type.SubscriptionSyncState;

@Entity
@Table(
        name = "subscription_sync_requests",
        uniqueConstraints = @UniqueConstraint(columnNames = {"user_id", "environment"}))
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class SubscriptionSyncRequest extends BaseEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "subscription_sync_request_id")
    private Long subscriptionSyncRequestId;

    @Column(name = "user_id", nullable = false)
    private Long userId;

    @Enumerated(EnumType.STRING)
    @Column(name = "environment", nullable = false, length = 16)
    private SubscriptionEnvironment environment;

    @Column(name = "requested_generation", nullable = false)
    private long requestedGeneration;

    @Column(name = "applied_generation", nullable = false)
    private long appliedGeneration;

    @Column(name = "claimed_generation")
    private Long claimedGeneration;

    @Column(name = "claim_token")
    private UUID claimToken;

    @Column(name = "lease_until")
    private Instant leaseUntil;

    @Enumerated(EnumType.STRING)
    @Column(name = "state", nullable = false, length = 16)
    private SubscriptionSyncState state;

    @Column(name = "group_operation_id")
    private Long groupOperationId;

    @Column(name = "next_attempt_at", nullable = false)
    private Instant nextAttemptAt;

    @Column(name = "attempts", nullable = false)
    private int attempts;

    @Column(name = "last_error_code", length = 64)
    private String lastErrorCode;

    @Column(name = "last_success_at")
    private Instant lastSuccessAt;

    public static SubscriptionSyncRequest pending(Long userId, SubscriptionEnvironment environment, Instant now) {
        SubscriptionSyncRequest request = new SubscriptionSyncRequest();
        request.userId = userId;
        request.environment = environment;
        request.state = SubscriptionSyncState.PENDING;
        request.requestedGeneration = 1;
        request.nextAttemptAt = now;
        return request;
    }

    /** 처리 중 재확인은 한 번의 dirty 후속 조회로 합친다. 현재 결과를 버리지 않는다. */
    public void request(Instant now) {
        if (state == SubscriptionSyncState.STOPPED) return;
        if (state == SubscriptionSyncState.PROCESSING) {
            if (claimedGeneration != null && requestedGeneration == claimedGeneration) requestedGeneration++;
            return;
        }
        if (state != SubscriptionSyncState.PENDING && state != SubscriptionSyncState.RETRY) requestedGeneration++;
        state = SubscriptionSyncState.PENDING;
        nextAttemptAt = now;
        attempts = 0;
    }

    public boolean canClaim(Instant now) {
        if (state == SubscriptionSyncState.STOPPED
                || state == SubscriptionSyncState.DEAD
                || state == SubscriptionSyncState.SUCCEEDED) return false;
        if (state == SubscriptionSyncState.PROCESSING) return leaseUntil != null && !now.isBefore(leaseUntil);
        return !now.isBefore(nextAttemptAt);
    }

    public void claim(UUID token, Long operationId, Instant now, Duration lease) {
        state = SubscriptionSyncState.PROCESSING;
        claimToken = token;
        groupOperationId = operationId;
        claimedGeneration = requestedGeneration;
        leaseUntil = now.plus(lease);
    }

    public boolean ownsClaim(UUID token, Instant now) {
        return state == SubscriptionSyncState.PROCESSING
                && token.equals(claimToken)
                && leaseUntil != null
                && now.isBefore(leaseUntil);
    }

    public void complete(UUID token, long generation, Instant now) {
        if (!ownsClaim(token, now)) return;
        appliedGeneration = generation;
        lastSuccessAt = now;
        attempts = 0;
        lastErrorCode = null;
        state = requestedGeneration > generation ? SubscriptionSyncState.PENDING : SubscriptionSyncState.SUCCEEDED;
        nextAttemptAt = now;
        releaseClaim();
    }

    public void fail(UUID token, Instant now, String errorCode, Instant retryAt, int maxAttempts) {
        if (!ownsClaim(token, now)) return;
        attempts++;
        lastErrorCode = errorCode;
        nextAttemptAt = retryAt;
        state = attempts >= maxAttempts ? SubscriptionSyncState.DEAD : SubscriptionSyncState.RETRY;
        releaseClaim();
    }

    public void stop() {
        state = SubscriptionSyncState.STOPPED;
        releaseClaim();
    }

    /** 활성 계정의 환경 허용 정책을 바꾼 경우에만 Recorder가 다시 열 수 있다. */
    public void reopenAllowed(Instant now) {
        if (state != SubscriptionSyncState.STOPPED) return;
        state = SubscriptionSyncState.PENDING;
        requestedGeneration++;
        nextAttemptAt = now;
        attempts = 0;
    }

    public void yieldToOwnership(UUID token, Instant now) {
        if (!ownsClaim(token, now)) return;
        state = SubscriptionSyncState.PENDING;
        nextAttemptAt = now;
        releaseClaim();
    }

    private void releaseClaim() {
        claimToken = null;
        claimedGeneration = null;
        leaseUntil = null;
        groupOperationId = null;
    }
}
