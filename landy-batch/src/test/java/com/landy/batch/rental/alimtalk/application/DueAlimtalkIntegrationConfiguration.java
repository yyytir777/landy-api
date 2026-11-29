package com.landy.batch.rental.alimtalk.application;

import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.persistence.autoconfigure.EntityScan;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.data.jpa.repository.config.EnableJpaRepositories;

import com.landy.batch.rental.alimtalk.implementation.DueAlimtalkAppender;
import com.landy.batch.rental.alimtalk.implementation.DueAlimtalkCandidateDispatcher;
import com.landy.batch.rental.alimtalk.implementation.DueAlimtalkEligibility;
import com.landy.batch.rental.alimtalk.implementation.DueAlimtalkOutboxReader;
import com.landy.batch.rental.alimtalk.implementation.DueAlimtalkOutboxRecorder;
import com.landy.batch.rental.alimtalk.implementation.DueAlimtalkReader;
import com.landy.batch.rental.room.implementation.ActiveRoomNameReader;
import com.landy.core.global.config.ClockConfig;
import com.landy.core.global.config.JpaConfig;
import com.landy.core.global.infra.persistence.ConstraintViolationClassifier;
import com.landy.core.rental.alimtalk.implementation.AlimtalkRecorder;
import com.landy.core.rental.alimtalk.implementation.message.AlimtalkMessageFactory;
import com.landy.core.rental.alimtalk.implementation.message.AlimtalkTemplateProvider;
import com.landy.core.rental.alimtalk.implementation.message.ApprovedAlimtalkSnapshotCodec;
import com.landy.core.rental.alimtalk.implementation.send.AlimtalkDispatcher;
import com.landy.core.rental.payment.implementation.PaymentAllocationPolicy;
import com.landy.core.rental.payment.implementation.calculation.DefaultPaymentRuleEngine;
import com.landy.core.rental.room.implementation.RoomNameResolver;
import com.landy.core.rental.tenant.implementation.TenantBillingDataLoader;
import com.landy.core.user.infra.alimtalk.UserAlimtalkAccountGate;

/** 납부일 배치 단계와 공용 core 저장소를 전체 실행 앱의 배선 없이 검증한다. */
@Configuration(proxyBeanMethods = false)
@org.springframework.boot.context.properties.EnableConfigurationProperties(
        com.landy.core.subscription.infra.revenuecat.RevenueCatProperties.class)
@EnableAutoConfiguration
@EntityScan("com.landy")
@EnableJpaRepositories("com.landy")
@Import({
    com.landy.core.usage.implementation.UsageAllowanceManager.class,
    com.landy.core.subscription.implementation.SubscriptionAccessReader.class,
    com.landy.core.user.infra.subscription.SubscriptionUserAccountAdapter.class,
    com.landy.core.user.infra.usage.UsageUserAccountAdapter.class,
    com.landy.core.user.implementation.UserReader.class,
    ClockConfig.class,
    JpaConfig.class,
    ConstraintViolationClassifier.class,
    DueAlimtalkGenerator.class,
    DueAlimtalkOutboxDispatcher.class,
    DueAlimtalkAppender.class,
    DueAlimtalkCandidateDispatcher.class,
    DueAlimtalkEligibility.class,
    DueAlimtalkOutboxReader.class,
    DueAlimtalkOutboxRecorder.class,
    com.landy.batch.rental.alimtalk.implementation.AlimtalkOutboxAudit.class,
    DueAlimtalkReader.class,
    AlimtalkRecorder.class,
    AlimtalkDispatcher.class,
    AlimtalkTemplateProvider.class,
    ApprovedAlimtalkSnapshotCodec.class,
    AlimtalkMessageFactory.class,
    TenantBillingDataLoader.class,
    RoomNameResolver.class,
    ActiveRoomNameReader.class,
    DefaultPaymentRuleEngine.class,
    PaymentAllocationPolicy.class,
    UserAlimtalkAccountGate.class
})
class DueAlimtalkIntegrationConfiguration {}
