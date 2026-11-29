package com.landy.core.rental.alimtalk.application;

import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Import;

import com.landy.core.global.config.AsyncConfig;
import com.landy.core.global.config.AsyncShutdownLifecycle;
import com.landy.core.rental.alimtalk.implementation.AlimtalkRecorder;
import com.landy.core.rental.alimtalk.implementation.DueAlimtalkSettingsUpdater;
import com.landy.core.rental.alimtalk.implementation.TenantAlimtalkManager;
import com.landy.core.rental.alimtalk.implementation.message.AlimtalkMessageFactory;
import com.landy.core.rental.alimtalk.implementation.message.AlimtalkTemplateProvider;
import com.landy.core.rental.alimtalk.implementation.message.ApprovedAlimtalkSnapshotCodec;
import com.landy.core.rental.alimtalk.implementation.send.AlimtalkDispatcher;
import com.landy.core.rental.alimtalk.infra.TenantAlimtalkRequestedListener;
import com.landy.core.rental.payment.implementation.PaymentAllocationPolicy;
import com.landy.core.rental.payment.implementation.calculation.DefaultPaymentRuleEngine;
import com.landy.core.rental.room.implementation.RoomNameResolver;
import com.landy.core.rental.tenant.implementation.TenantBillingDataLoader;
import com.landy.core.user.infra.alimtalk.UserAlimtalkAccountGate;

/** 실제 커밋·비동기 이벤트·발송 기록을 함께 검증하되 외부 공급자는 각 테스트가 대체한다. */
@org.springframework.boot.context.properties.EnableConfigurationProperties(
        com.landy.core.subscription.infra.revenuecat.RevenueCatProperties.class)
@TestConfiguration(proxyBeanMethods = false)
@Import({
    com.landy.core.usage.implementation.UsageAllowanceManager.class,
    com.landy.core.subscription.implementation.SubscriptionAccessReader.class,
    com.landy.core.user.infra.subscription.SubscriptionUserAccountAdapter.class,
    com.landy.core.user.infra.usage.UsageUserAccountAdapter.class,
    com.landy.core.user.implementation.UserReader.class,
    TenantAlimtalkService.class,
    TenantAlimtalkManager.class,
    DueAlimtalkSettingsUpdater.class,
    AlimtalkRecorder.class,
    AlimtalkDispatcher.class,
    AlimtalkTemplateProvider.class,
    ApprovedAlimtalkSnapshotCodec.class,
    AlimtalkMessageFactory.class,
    TenantBillingDataLoader.class,
    RoomNameResolver.class,
    DefaultPaymentRuleEngine.class,
    PaymentAllocationPolicy.class,
    UserAlimtalkAccountGate.class,
    TenantAlimtalkRequestedListener.class,
    AsyncConfig.class,
    AsyncShutdownLifecycle.class
})
class TenantAlimtalkIntegrationConfiguration {}
