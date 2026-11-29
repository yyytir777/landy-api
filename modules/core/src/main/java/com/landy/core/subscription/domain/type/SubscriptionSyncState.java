package com.landy.core.subscription.domain.type;

public enum SubscriptionSyncState {
    PENDING,
    PROCESSING,
    RETRY,
    SUCCEEDED,
    DEAD,
    STOPPED
}
