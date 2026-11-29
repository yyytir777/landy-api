package com.landy.usecases.subscription.application.dto;

/** 내부 숫자 ID와 분리한 RevenueCat 고객 식별자다. */
public record SubscriptionIdentityResponse(String appUserId) {

    public static SubscriptionIdentityResponse of(String appUserId) {
        return new SubscriptionIdentityResponse(appUserId);
    }
}
