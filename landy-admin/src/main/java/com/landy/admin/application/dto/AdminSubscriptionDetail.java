package com.landy.admin.application.dto;

import java.time.Instant;
import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

import com.landy.admin.domain.type.AdminSubscriptionEnvironment;
import com.landy.admin.domain.type.AdminSubscriptionSyncState;

/** 실효 혜택과 결제 자동 갱신을 분리한다. 영구 서버 혜택이 있어도 스토어 갱신 정보를 숨기지 않는다. */
public record AdminSubscriptionDetail(
        Long userId,
        UUID appUserId,
        LocalDateTime withdrawnAt,
        EffectiveAccess effectiveAccess,
        List<StoreSubscription> storeSubscriptions,
        List<AdminSubscriptionGrantSummary> grants,
        List<SyncStatus> syncStatuses) {

    public static AdminSubscriptionDetail of(
            Long userId,
            UUID appUserId,
            LocalDateTime withdrawnAt,
            EffectiveAccess effectiveAccess,
            List<StoreSubscription> storeSubscriptions,
            List<AdminSubscriptionGrantSummary> grants,
            List<SyncStatus> syncStatuses) {
        return new AdminSubscriptionDetail(
                userId, appUserId, withdrawnAt, effectiveAccess, storeSubscriptions, grants, syncStatuses);
    }

    public record EffectiveAccess(
            String tier,
            boolean active,
            boolean permanent,
            Instant validUntil,
            Instant verificationRequiredAt,
            String verificationState,
            List<String> sources) {

        public static EffectiveAccess of(
                String tier,
                boolean active,
                boolean permanent,
                Instant validUntil,
                Instant verificationRequiredAt,
                String verificationState,
                List<String> sources) {
            return new EffectiveAccess(
                    tier, active, permanent, validUntil, verificationRequiredAt, verificationState, sources);
        }
    }

    public record StoreSubscription(
            Long id,
            AdminSubscriptionEnvironment environment,
            String revenuecatSubscriptionId,
            String productId,
            String productIdentifier,
            String plan,
            String store,
            String status,
            boolean givesAccess,
            boolean active,
            String autoRenewalStatus,
            Instant currentPeriodEnd,
            Instant accessEnd,
            Instant verifiedAccessUntil,
            String managementUrl,
            Instant fetchedAt,
            LocalDateTime deletedAt) {

        public static StoreSubscription of(
                Long id,
                AdminSubscriptionEnvironment environment,
                String revenuecatSubscriptionId,
                String productId,
                String productIdentifier,
                String plan,
                String store,
                String status,
                boolean givesAccess,
                boolean active,
                String autoRenewalStatus,
                Instant currentPeriodEnd,
                Instant accessEnd,
                Instant verifiedAccessUntil,
                String managementUrl,
                Instant fetchedAt,
                LocalDateTime deletedAt) {
            return new StoreSubscription(
                    id,
                    environment,
                    revenuecatSubscriptionId,
                    productId,
                    productIdentifier,
                    plan,
                    store,
                    status,
                    givesAccess,
                    active,
                    autoRenewalStatus,
                    currentPeriodEnd,
                    accessEnd,
                    verifiedAccessUntil,
                    managementUrl,
                    fetchedAt,
                    deletedAt);
        }
    }

    public record SyncStatus(
            AdminSubscriptionEnvironment environment,
            AdminSubscriptionSyncState state,
            long requestedGeneration,
            long appliedGeneration,
            Instant nextAttemptAt,
            int attempts,
            String lastErrorCode,
            Instant lastSuccessAt) {

        public static SyncStatus of(
                AdminSubscriptionEnvironment environment,
                AdminSubscriptionSyncState state,
                long requestedGeneration,
                long appliedGeneration,
                Instant nextAttemptAt,
                int attempts,
                String lastErrorCode,
                Instant lastSuccessAt) {
            return new SyncStatus(
                    environment,
                    state,
                    requestedGeneration,
                    appliedGeneration,
                    nextAttemptAt,
                    attempts,
                    lastErrorCode,
                    lastSuccessAt);
        }
    }
}
