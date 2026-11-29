package com.landy.usecases.subscription.application.dto;

/** 요청 처리 완료 여부와 현재 DB 상태다. pending은 HTTP 어댑터가 202로 표현한다. */
public record SubscriptionSyncResult(boolean pending, SubscriptionResponse subscription) {

    public static SubscriptionSyncResult of(boolean pending, SubscriptionResponse subscription) {
        return new SubscriptionSyncResult(pending, subscription);
    }
}
