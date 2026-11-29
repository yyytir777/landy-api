package com.landy.core.subscription.implementation;

import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import lombok.RequiredArgsConstructor;

import com.landy.core.subscription.implementation.port.SubscriptionAccountPort;
import com.landy.usecases.subscription.application.dto.SubscriptionIdentityResponse;

/** 가입 시 확정한 UUID를 읽으며 조회로 새 혜택이나 식별자를 만들지 않는다. */
@Component
@RequiredArgsConstructor
public class SubscriptionIdentityReader {

    private final SubscriptionAccountPort subscriptionAccountPort;

    @Transactional(readOnly = true)
    public SubscriptionIdentityResponse read(Long userId) {
        SubscriptionAccountPort.Account account = subscriptionAccountPort.requireActive(userId);
        return SubscriptionIdentityResponse.of(account.userUuid().toString());
    }
}
