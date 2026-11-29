package com.landy.admin.domain.type;

/** 사용자별 구독 동기화 coordinator의 저장 어휘다. */
public enum AdminSubscriptionSyncState {
    PENDING,
    PROCESSING,
    RETRY,
    SUCCEEDED,
    DEAD,
    STOPPED
}
