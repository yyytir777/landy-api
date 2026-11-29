package com.landy.usecases.subscription.application;

import com.landy.usecases.subscription.application.dto.SubscriptionIdentityResponse;
import com.landy.usecases.subscription.application.dto.SubscriptionResponse;
import com.landy.usecases.subscription.application.dto.SubscriptionSyncResult;

/** 앱 구독의 식별·실효 혜택 조회와 스토어 상태 재확인 계약이다. */
public interface SubscriptionUseCase {

    SubscriptionIdentityResponse getIdentity(Long userId);

    SubscriptionResponse getSubscription(Long userId);

    SubscriptionSyncResult synchronize(Long userId, String requestKey);
}
