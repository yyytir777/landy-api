package com.landy.core.subscription.implementation;

import static com.landy.core.subscription.infra.revenuecat.RevenueCatTestFixtures.CLOCK;
import static com.landy.core.subscription.infra.revenuecat.RevenueCatTestFixtures.CUSTOMER;
import static com.landy.core.subscription.infra.revenuecat.RevenueCatTestFixtures.NOW;
import static com.landy.core.subscription.infra.revenuecat.RevenueCatTestFixtures.disabledProperties;
import static com.landy.core.subscription.infra.revenuecat.RevenueCatTestFixtures.properties;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.mock;

import java.time.Duration;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import com.landy.core.subscription.domain.entity.StoreSubscription;
import com.landy.core.subscription.domain.entity.SubscriptionSyncRequest;
import com.landy.core.subscription.domain.type.SubscriptionEnvironment;
import com.landy.core.subscription.implementation.port.SubscriptionAccountPort;
import com.landy.core.subscription.infra.persistence.StoreSubscriptionRepository;
import com.landy.core.subscription.infra.persistence.SubscriptionGrantRepository;
import com.landy.core.subscription.infra.persistence.SubscriptionSyncRequestRepository;
import com.landy.core.subscription.infra.revenuecat.RevenueCatProperties;
import com.landy.usecases.subscription.application.dto.SubscriptionResponse;

/** 지난 스토어 근거는 원천을 다시 확인할 수 있을 때만 확인 대기로 둔다. */
class SubscriptionAccessReaderTest {

    private static final Long USER_ID = 1L;

    private final SubscriptionAccountPort accounts = mock(SubscriptionAccountPort.class);
    private final SubscriptionGrantRepository grants = mock(SubscriptionGrantRepository.class);
    private final StoreSubscriptionRepository stores = mock(StoreSubscriptionRepository.class);
    private final SubscriptionSyncRequestRepository requests = mock(SubscriptionSyncRequestRepository.class);

    @Test
    void expiredStoreAccessAwaitsVerificationWhileTheProviderCanBeChecked() {
        SubscriptionResponse.EffectiveAccess access = readExpiredStoreAccess(properties());

        assertThat(access.tier()).isEqualTo("UNKNOWN");
        assertThat(access.verificationState()).isEqualTo("VERIFICATION_REQUIRED");
    }

    @Test
    void disabledProviderDoesNotLeaveExpiredStoreAccessWaitingForVerification() {
        // 연동을 끈 동안에는 다시 확인할 수 없으므로 DB에 남은 유효 기간이 지나면 FREE다.
        SubscriptionResponse.EffectiveAccess access = readExpiredStoreAccess(disabledProperties());

        assertThat(access.tier()).isEqualTo("FREE");
        assertThat(access.active()).isFalse();
        assertThat(access.verificationState()).isEqualTo("VERIFIED");
    }

    @Test
    void disabledProviderStillHonoursStoreAccessUntilItsVerifiedEnd() {
        given(accounts.requireActive(USER_ID))
                .willReturn(new SubscriptionAccountPort.Account(USER_ID, CUSTOMER, true, false));
        given(stores.findAllByUserIdAndDeletedAtIsNull(USER_ID)).willReturn(List.of(storeAccess(NOW.plusSeconds(60))));
        given(grants.findByUserIdAndDeletedAtIsNull(USER_ID)).willReturn(List.of());
        given(requests.findAllByUserId(USER_ID)).willReturn(List.of());

        SubscriptionResponse.EffectiveAccess access =
                reader(disabledProperties()).read(USER_ID).effectiveAccess();

        assertThat(access.tier()).isEqualTo("PRO");
        assertThat(access.validUntil()).isEqualTo(NOW.plusSeconds(60));
    }

    private SubscriptionResponse.EffectiveAccess readExpiredStoreAccess(RevenueCatProperties properties) {
        given(accounts.requireActive(USER_ID))
                .willReturn(new SubscriptionAccountPort.Account(USER_ID, CUSTOMER, true, false));
        given(stores.findAllByUserIdAndDeletedAtIsNull(USER_ID)).willReturn(List.of(storeAccess(NOW.minusSeconds(1))));
        given(grants.findByUserIdAndDeletedAtIsNull(USER_ID)).willReturn(List.of());
        given(requests.findAllByUserId(USER_ID)).willReturn(List.of(succeededSync()));
        return reader(properties).read(USER_ID).effectiveAccess();
    }

    private SubscriptionAccessReader reader(RevenueCatProperties properties) {
        return new SubscriptionAccessReader(accounts, grants, stores, requests, properties, CLOCK);
    }

    /** 마지막 확인은 성공했지만 그 뒤 스토어 접근 기간이 지난 상태다. */
    private static SubscriptionSyncRequest succeededSync() {
        SubscriptionSyncRequest request =
                SubscriptionSyncRequest.pending(USER_ID, SubscriptionEnvironment.PRODUCTION, NOW.minusSeconds(600));
        UUID token = UUID.randomUUID();
        request.claim(token, null, NOW.minusSeconds(600), Duration.ofMinutes(2));
        request.complete(token, request.getClaimedGeneration(), NOW.minusSeconds(590));
        return request;
    }

    private static StoreSubscription storeAccess(java.time.Instant accessEnd) {
        return StoreSubscription.builder()
                .userId(USER_ID)
                .environment(SubscriptionEnvironment.PRODUCTION)
                .revenuecatSubscriptionId("sub_" + UUID.randomUUID())
                .productId("prod_monthly")
                .productIdentifier("landy_pro:monthly")
                .plan("MONTHLY")
                .store("PLAY_STORE")
                .status("ACTIVE")
                .givesAccess(true)
                .autoRenewalStatus("WILL_RENEW")
                .currentPeriodEnd(accessEnd)
                .accessEnd(accessEnd)
                .fetchedAt(NOW.minusSeconds(590))
                .appliedGeneration(1)
                .build();
    }
}
