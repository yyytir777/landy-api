package com.landy.core.subscription.infra.revenuecat;

import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

import com.landy.core.subscription.domain.event.SubscriptionWebhookQueued;
import com.landy.core.subscription.implementation.sync.SubscriptionSyncDispatcher;
import com.landy.usecases.global.exception.BusinessException;

/** 전달은 DB queue가 보장하고 JVM 이벤트는 빠른 처리만 담당한다. */
@Component
@RequiredArgsConstructor
@Slf4j
public class SubscriptionWebhookQueuedListener {

    private final SubscriptionSyncDispatcher subscriptionSyncDispatcher;

    @Async
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void afterCommit(SubscriptionWebhookQueued event) {
        try {
            subscriptionSyncDispatcher.processPending(event.userIds(), event.environment());
        } catch (BusinessException exception) {
            log.debug("RevenueCat 웹훅 즉시 처리 실패는 저장된 queue에서 재시도합니다.");
        } catch (RuntimeException exception) {
            log.warn(
                    "RevenueCat 웹훅 즉시 동기화 지연: causeType={}",
                    exception.getClass().getSimpleName());
        }
    }
}
