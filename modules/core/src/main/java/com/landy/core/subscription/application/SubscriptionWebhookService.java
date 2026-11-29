package com.landy.core.subscription.application;

import org.springframework.stereotype.Service;

import lombok.RequiredArgsConstructor;

import com.landy.core.subscription.implementation.sync.RevenueCatWebhookReceiver;
import com.landy.usecases.subscription.application.SubscriptionWebhookUseCase;
import com.landy.usecases.subscription.application.dto.RevenueCatWebhookCommand;

/** 검증·영속 수신 단계를 조립한다. HTTP 성공은 수신 commit 이후에만 반환한다. */
@Service
@RequiredArgsConstructor
public class SubscriptionWebhookService implements SubscriptionWebhookUseCase {

    private final RevenueCatWebhookReceiver revenueCatWebhookReceiver;

    @Override
    public void accept(RevenueCatWebhookCommand command) {
        revenueCatWebhookReceiver.accept(command.rawBody(), command.authorization(), command.signature());
    }
}
