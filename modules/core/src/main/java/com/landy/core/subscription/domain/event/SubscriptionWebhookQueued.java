package com.landy.core.subscription.domain.event;

import java.util.List;

import com.landy.core.subscription.domain.type.SubscriptionEnvironment;

/** 인증된 원천 이벤트와 현재 상태 재확인 신호가 함께 커밋되었다. */
public record SubscriptionWebhookQueued(List<Long> userIds, SubscriptionEnvironment environment) {}
