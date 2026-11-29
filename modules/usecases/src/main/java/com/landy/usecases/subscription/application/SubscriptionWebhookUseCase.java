package com.landy.usecases.subscription.application;

import com.landy.usecases.subscription.application.dto.RevenueCatWebhookCommand;

/** 검증된 외부 구독 사건을 영속 수신하고 재확인 요청으로 연결한다. */
public interface SubscriptionWebhookUseCase {

    void accept(RevenueCatWebhookCommand command);
}
