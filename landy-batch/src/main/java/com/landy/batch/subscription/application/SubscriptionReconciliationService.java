package com.landy.batch.subscription.application;

import java.time.Instant;
import java.util.List;

import org.springframework.stereotype.Service;

import lombok.RequiredArgsConstructor;

import com.landy.batch.subscription.implementation.SubscriptionReconciliationTargetReader;
import com.landy.core.subscription.implementation.sync.SubscriptionSyncDispatcher;

/** 배치 대상 조회와 사용자 경로의 동일 동기화 규칙을 조립한다. 외부 조회 중 DB 트랜잭션을 열지 않는다. */
@Service
@RequiredArgsConstructor
public class SubscriptionReconciliationService {

    private final SubscriptionReconciliationTargetReader subscriptionReconciliationTargetReader;
    private final SubscriptionSyncDispatcher subscriptionSyncDispatcher;

    public List<Long> findCandidates(Instant now, int limit) {
        return subscriptionReconciliationTargetReader.readCandidates(now, limit);
    }

    public void reconcile(Long userId) {
        subscriptionSyncDispatcher.reconcile(userId);
    }
}
