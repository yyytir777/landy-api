package com.landy.core.subscription.implementation.sync;

import java.util.List;
import java.util.UUID;

import com.landy.core.subscription.domain.type.SubscriptionEnvironment;

public record IncomingSubscriptionWebhook(
        String eventId,
        String eventType,
        SubscriptionEnvironment environment,
        String appId,
        List<UUID> targetUuids,
        boolean transfer,
        boolean ignored,
        String payloadHash,
        String redactedPayload) {}
