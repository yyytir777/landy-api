package com.landy.core.subscription.implementation.sync;

import java.time.Instant;
import java.util.UUID;

import com.landy.core.subscription.domain.entity.StoreSubscription;
import com.landy.core.subscription.domain.type.SubscriptionEnvironment;

public record SubscriptionSnapshot(
        String subscriptionId,
        UUID customerId,
        String productId,
        String productIdentifier,
        String plan,
        String store,
        String status,
        boolean givesAccess,
        String autoRenewalStatus,
        Instant currentPeriodEnd,
        Instant accessEnd,
        Instant verifiedAccessUntil,
        String managementUrl,
        Instant fetchedAt) {

    public StoreSubscription toEntity(Long userId, SubscriptionEnvironment environment, long generation) {
        return StoreSubscription.builder()
                .userId(userId)
                .environment(environment)
                .revenuecatSubscriptionId(subscriptionId)
                .productId(productId)
                .productIdentifier(productIdentifier)
                .plan(plan)
                .store(store)
                .status(status)
                .givesAccess(givesAccess)
                .autoRenewalStatus(autoRenewalStatus)
                .currentPeriodEnd(currentPeriodEnd)
                .accessEnd(accessEnd)
                .verifiedAccessUntil(verifiedAccessUntil)
                .managementUrl(managementUrl)
                .fetchedAt(fetchedAt)
                .appliedGeneration(generation)
                .build();
    }
}
