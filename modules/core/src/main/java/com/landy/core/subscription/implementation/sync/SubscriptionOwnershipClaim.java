package com.landy.core.subscription.implementation.sync;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.landy.core.subscription.domain.type.SubscriptionEnvironment;
import com.landy.core.subscription.implementation.port.SubscriptionAccountPort.Account;

public record SubscriptionOwnershipClaim(
        Long operationId,
        SubscriptionEnvironment environment,
        UUID token,
        List<Account> accounts,
        Map<Long, Long> generations,
        int attempts) {}
