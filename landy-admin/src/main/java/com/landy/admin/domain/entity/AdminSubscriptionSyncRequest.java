package com.landy.admin.domain.entity;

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

import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

import com.landy.admin.domain.type.AdminSubscriptionEnvironment;
import com.landy.admin.domain.type.AdminSubscriptionSyncState;
import com.landy.admin.global.entity.AdminBaseEntity;

/** 사용자·환경별 coordinator를 관리자 독립 실행에서도 읽고 재확인을 요청한다. 실행 빈을 직접 호출하지 않는다. */
@Entity(name = "AdminSubscriptionSyncRequest")
@Table(name = "subscription_sync_requests")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class AdminSubscriptionSyncRequest extends AdminBaseEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "subscription_sync_request_id")
    private Long subscriptionSyncRequestId;

    @Column(name = "user_id", nullable = false)
    private Long userId;

    @Enumerated(EnumType.STRING)
    @Column(name = "environment", nullable = false, length = 16)
    private AdminSubscriptionEnvironment environment;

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
    private AdminSubscriptionSyncState state;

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

    public static AdminSubscriptionSyncRequest pending(
            Long userId, AdminSubscriptionEnvironment environment, Instant now) {
        AdminSubscriptionSyncRequest request = new AdminSubscriptionSyncRequest();
        request.userId = userId;
        request.environment = environment;
        request.state = AdminSubscriptionSyncState.PENDING;
        request.requestedGeneration = 1;
        request.nextAttemptAt = now;
        return request;
    }

    /** 처리 중 반복 요청은 현재 조회 결과를 버리지 않고 한 번의 후속 재확인으로 합친다. */
    public void request(Instant now) {
        if (state == AdminSubscriptionSyncState.STOPPED) return;
        if (state == AdminSubscriptionSyncState.PROCESSING) {
            if (claimedGeneration != null && requestedGeneration == claimedGeneration) requestedGeneration++;
            return;
        }
        if (state != AdminSubscriptionSyncState.PENDING && state != AdminSubscriptionSyncState.RETRY)
            requestedGeneration++;
        state = AdminSubscriptionSyncState.PENDING;
        nextAttemptAt = now;
        attempts = 0;
    }

    /** 활성 계정과 현재 허용 환경을 Recorder가 확인한 뒤에만 중단했던 환경의 요청을 다시 연다. */
    public void reopenAllowed(Instant now) {
        if (state != AdminSubscriptionSyncState.STOPPED) return;
        state = AdminSubscriptionSyncState.PENDING;
        requestedGeneration++;
        nextAttemptAt = now;
        attempts = 0;
    }
}
