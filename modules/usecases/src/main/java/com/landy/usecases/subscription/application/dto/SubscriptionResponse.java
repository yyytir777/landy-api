package com.landy.usecases.subscription.application.dto;

import java.time.Instant;
import java.util.List;

/** 결제 정보와 서버 부여 근거를 함께 읽되 실효 혜택과 청구 상태는 구분한다. */
public record SubscriptionResponse(
        EffectiveAccess effectiveAccess, List<StoreSubscription> storeSubscriptions, SyncState sync) {

    public static SubscriptionResponse of(
            EffectiveAccess effectiveAccess, List<StoreSubscription> storeSubscriptions, SyncState sync) {
        return new SubscriptionResponse(effectiveAccess, storeSubscriptions, sync);
    }

    public SubscriptionResponse {
        storeSubscriptions = List.copyOf(storeSubscriptions);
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

        public EffectiveAccess {
            sources = List.copyOf(sources);
        }
    }

    public record StoreSubscription(
            String plan,
            String store,
            String status,
            String autoRenewalStatus,
            Instant currentPeriodEnd,
            Instant accessEnd,
            String managementUrl,
            String environment) {

        public static StoreSubscription of(
                String plan,
                String store,
                String status,
                String autoRenewalStatus,
                Instant currentPeriodEnd,
                Instant accessEnd,
                String managementUrl,
                String environment) {
            return new StoreSubscription(
                    plan, store, status, autoRenewalStatus, currentPeriodEnd, accessEnd, managementUrl, environment);
        }
    }

    public record SyncState(String state, Instant lastSucceededAt) {

        public static SyncState of(String state, Instant lastSucceededAt) {
            return new SyncState(state, lastSucceededAt);
        }
    }
}
