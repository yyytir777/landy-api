package com.landy.core.subscription.implementation.sync;

import java.util.UUID;

import com.landy.core.subscription.domain.type.SubscriptionEnvironment;

public record SubscriptionSyncClaim(
        Long userId, UUID userUuid, SubscriptionEnvironment environment, UUID token, long generation, int attempts) {}
