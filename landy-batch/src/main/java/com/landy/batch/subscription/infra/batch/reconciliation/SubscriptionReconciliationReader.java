package com.landy.batch.subscription.infra.batch.reconciliation;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Iterator;

import org.springframework.batch.infrastructure.item.ItemReader;

import com.landy.batch.subscription.application.SubscriptionReconciliationService;

/** 처리로 신선도 순서가 바뀌어도 offset 건너뛰기가 없도록 한 실행의 제한된 후보 목록을 한 번만 읽는다. */
public class SubscriptionReconciliationReader implements ItemReader<Long> {

    public static final String SUBSCRIPTION_RECONCILIATION_READER_NAME = "subscriptionReconciliationReader";

    private final SubscriptionReconciliationService subscriptionReconciliationService;
    private final Clock clock;
    private final int maxUsers;
    private final Duration maxRuntime;
    private Iterator<Long> candidates;
    private Instant deadline;

    public SubscriptionReconciliationReader(
            SubscriptionReconciliationService subscriptionReconciliationService,
            Clock clock,
            int maxUsers,
            Duration maxRuntime) {
        if (maxUsers < 4)
            throw new IllegalArgumentException("subscription.reconciliation.max-users-per-run은 4 이상이어야 합니다.");
        if (maxRuntime.isNegative() || maxRuntime.isZero()) {
            throw new IllegalArgumentException("subscription.reconciliation.max-runtime은 양수여야 합니다.");
        }
        this.subscriptionReconciliationService = subscriptionReconciliationService;
        this.clock = clock;
        this.maxUsers = maxUsers;
        this.maxRuntime = maxRuntime;
    }

    @Override
    public Long read() {
        if (Thread.currentThread().isInterrupted()) throw new IllegalStateException("구독 동기화 Batch 종료 요청을 받았습니다.");
        if (candidates == null) {
            Instant now = clock.instant();
            deadline = now.plus(maxRuntime);
            candidates = subscriptionReconciliationService
                    .findCandidates(now, maxUsers)
                    .iterator();
        }
        if (!clock.instant().isBefore(deadline)) return null;
        return candidates.hasNext() ? candidates.next() : null;
    }
}
