package com.landy.core.subscription.implementation;

import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import lombok.RequiredArgsConstructor;

import com.landy.core.subscription.domain.entity.StoreSubscription;
import com.landy.core.subscription.domain.entity.SubscriptionGrant;
import com.landy.core.subscription.domain.entity.SubscriptionSyncRequest;
import com.landy.core.subscription.domain.type.SubscriptionEnvironment;
import com.landy.core.subscription.domain.type.SubscriptionSyncState;
import com.landy.core.subscription.implementation.port.SubscriptionAccountPort;
import com.landy.core.subscription.infra.persistence.StoreSubscriptionRepository;
import com.landy.core.subscription.infra.persistence.SubscriptionGrantRepository;
import com.landy.core.subscription.infra.persistence.SubscriptionSyncRequestRepository;
import com.landy.core.subscription.infra.revenuecat.RevenueCatProperties;
import com.landy.usecases.subscription.application.dto.SubscriptionResponse;

/** 매 조회 DB의 모든 근거를 합산하며 스토어 자동 갱신 정보는 grant에 가리지 않는다. */
@Component
@RequiredArgsConstructor
public class SubscriptionAccessReader {

    private final SubscriptionAccountPort subscriptionAccountPort;
    private final SubscriptionGrantRepository subscriptionGrantRepository;
    private final StoreSubscriptionRepository storeSubscriptionRepository;
    private final SubscriptionSyncRequestRepository subscriptionSyncRequestRepository;
    private final RevenueCatProperties revenueCatProperties;
    private final Clock clock;

    @Transactional(readOnly = true)
    public SubscriptionResponse read(Long userId) {
        SubscriptionAccountPort.Account account = subscriptionAccountPort.requireActive(userId);
        Instant now = clock.instant();
        List<SubscriptionEnvironment> environments =
                revenueCatProperties.environmentsFor(account.userUuid(), account.reviewAccount());
        List<StoreSubscription> stores = storeSubscriptionRepository.findAllByUserIdAndDeletedAtIsNull(userId).stream()
                .filter(store -> environments.contains(store.getEnvironment()))
                .toList();
        List<SubscriptionGrant> grants = subscriptionGrantRepository.findByUserIdAndDeletedAtIsNull(userId).stream()
                .filter(grant -> grant.grantsAccessAt(now))
                .toList();
        List<SubscriptionSyncRequest> requests = subscriptionSyncRequestRepository.findAllByUserId(userId).stream()
                .filter(request -> !request.isDeleted() && environments.contains(request.getEnvironment()))
                .toList();
        List<StoreSubscription> activeStores =
                stores.stream().filter(store -> store.hasAccess(now)).toList();
        boolean active = !grants.isEmpty() || !activeStores.isEmpty();
        boolean permanent = grants.stream().anyMatch(SubscriptionGrant::isPermanent);
        Instant bound = null;
        if (!permanent) {
            for (SubscriptionGrant grant : grants) bound = later(bound, grant.getExpiresAt());
            for (StoreSubscription store : activeStores) bound = later(bound, store.accessBound());
        }
        Instant verificationAt = null;
        if (grants.isEmpty()) {
            for (StoreSubscription store : activeStores) {
                if (store.getVerifiedAccessUntil() != null)
                    verificationAt = earlier(verificationAt, store.getVerifiedAccessUntil());
            }
        }
        // 원천 연동을 끈 동안에는 재확인 자체가 불가능하다. 지난 스토어 근거를 확인 대기로 두면 연동을 다시 켤 때까지
        // UNKNOWN에서 벗어나지 못하고 무료 횟수도 막히므로, DB에 남은 유효 기간까지만 Pro로 인정하고 그 뒤는 FREE다.
        boolean verificationRequired = !active
                && revenueCatProperties.enabled()
                && (stores.stream().anyMatch(StoreSubscription::isGivesAccess)
                        || requests.isEmpty()
                        || requests.stream()
                                .anyMatch(request -> request.getState() != SubscriptionSyncState.SUCCEEDED
                                        && request.getState() != SubscriptionSyncState.STOPPED));
        List<String> sources = new ArrayList<>();
        if (!activeStores.isEmpty()) sources.add("REVENUECAT");
        if (!grants.isEmpty()) sources.add("SERVER_GRANT");
        SubscriptionResponse.EffectiveAccess access = SubscriptionResponse.EffectiveAccess.of(
                active ? "PRO" : verificationRequired ? "UNKNOWN" : "FREE",
                active,
                permanent,
                bound,
                verificationAt,
                verificationRequired ? "VERIFICATION_REQUIRED" : "VERIFIED",
                sources);
        List<SubscriptionResponse.StoreSubscription> details = stores.stream()
                .map(store -> SubscriptionResponse.StoreSubscription.of(
                        store.getPlan(),
                        store.getStore(),
                        store.getStatus(),
                        store.getAutoRenewalStatus(),
                        store.getCurrentPeriodEnd(),
                        store.getAccessEnd(),
                        store.getManagementUrl(),
                        store.getEnvironment().name()))
                .toList();
        Instant lastSuccess = requests.stream()
                .map(SubscriptionSyncRequest::getLastSuccessAt)
                .filter(java.util.Objects::nonNull)
                .min(Instant::compareTo)
                .orElse(null);
        String syncState;
        if (!revenueCatProperties.enabled()) syncState = "DISABLED";
        else if (requests.stream()
                .anyMatch(request -> request.getState() == SubscriptionSyncState.PENDING
                        || request.getState() == SubscriptionSyncState.PROCESSING)) syncState = "PENDING";
        else if (requests.stream()
                .anyMatch(request -> request.getState() == SubscriptionSyncState.RETRY
                        || request.getState() == SubscriptionSyncState.DEAD)) syncState = "ERROR";
        else syncState = lastSuccess == null ? "UNVERIFIED" : "FRESH";
        SubscriptionResponse.SyncState sync = SubscriptionResponse.SyncState.of(syncState, lastSuccess);
        return SubscriptionResponse.of(access, details, sync);
    }

    /**
     * 허용된 환경에 원천 접근 근거가 남아 있는지 확인한다. UNKNOWN 자체를 FREE로 바꾸지 않고,
     * 이전에 확인한 접근이 불명확한 계정의 무료분만 보호할 때 사용한다.
     */
    @Transactional(readOnly = true)
    public boolean hasPriorStoreAccessEvidence(Long userId) {
        SubscriptionAccountPort.Account account = subscriptionAccountPort.requireActive(userId);
        List<SubscriptionEnvironment> environments =
                revenueCatProperties.environmentsFor(account.userUuid(), account.reviewAccount());
        return storeSubscriptionRepository.findAllByUserIdAndDeletedAtIsNull(userId).stream()
                .anyMatch(store -> environments.contains(store.getEnvironment()) && store.isGivesAccess());
    }

    private static Instant later(Instant left, Instant right) {
        return left == null ? right : right == null || left.isAfter(right) ? left : right;
    }

    private static Instant earlier(Instant left, Instant right) {
        return left == null ? right : right == null || left.isBefore(right) ? left : right;
    }
}
