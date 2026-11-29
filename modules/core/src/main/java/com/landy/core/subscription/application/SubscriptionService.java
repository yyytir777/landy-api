package com.landy.core.subscription.application;

import org.springframework.stereotype.Service;

import lombok.RequiredArgsConstructor;

import com.landy.core.subscription.implementation.SubscriptionAccessReader;
import com.landy.core.subscription.implementation.SubscriptionIdentityReader;
import com.landy.core.subscription.implementation.sync.SubscriptionUserSyncRunner;
import com.landy.usecases.subscription.application.SubscriptionUseCase;
import com.landy.usecases.subscription.application.dto.SubscriptionIdentityResponse;
import com.landy.usecases.subscription.application.dto.SubscriptionResponse;
import com.landy.usecases.subscription.application.dto.SubscriptionSyncResult;

/** 부작용 없는 로컬 조회와 외부 확인을 분리하고, 외부 호출 뒤 현재 DB 혜택을 반환한다. */
@Service
@RequiredArgsConstructor
public class SubscriptionService implements SubscriptionUseCase {

    private final SubscriptionIdentityReader subscriptionIdentityReader;
    private final SubscriptionAccessReader subscriptionAccessReader;
    private final SubscriptionUserSyncRunner subscriptionUserSyncRunner;

    @Override
    public SubscriptionIdentityResponse getIdentity(Long userId) {
        return subscriptionIdentityReader.read(userId);
    }

    @Override
    public SubscriptionResponse getSubscription(Long userId) {
        return subscriptionAccessReader.read(userId);
    }

    @Override
    public SubscriptionSyncResult synchronize(Long userId, String requestKey) {
        boolean pending =
                subscriptionUserSyncRunner.synchronize(userId, requestKey).pending();
        SubscriptionResponse subscription = subscriptionAccessReader.read(userId);
        return SubscriptionSyncResult.of(pending, subscription);
    }
}
