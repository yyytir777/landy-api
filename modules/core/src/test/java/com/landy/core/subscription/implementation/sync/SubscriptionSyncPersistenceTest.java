package com.landy.core.subscription.implementation.sync;

import static com.landy.core.subscription.infra.revenuecat.RevenueCatTestFixtures.CLOCK;
import static com.landy.core.subscription.infra.revenuecat.RevenueCatTestFixtures.NOW;
import static com.landy.core.subscription.infra.revenuecat.RevenueCatTestFixtures.properties;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.any;
import static org.mockito.Mockito.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.aop.framework.ProxyFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.AnnotationTransactionAttributeSource;
import org.springframework.transaction.interceptor.TransactionInterceptor;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.landy.core.subscription.domain.entity.StoreSubscription;
import com.landy.core.subscription.domain.entity.SubscriptionSyncRequest;
import com.landy.core.subscription.domain.type.SubscriptionEnvironment;
import com.landy.core.subscription.domain.type.SubscriptionSyncState;
import com.landy.core.subscription.infra.persistence.StoreSubscriptionRepository;
import com.landy.core.subscription.infra.persistence.SubscriptionOwnershipOperationRepository;
import com.landy.core.subscription.infra.persistence.SubscriptionSyncReceiptRepository;
import com.landy.core.subscription.infra.persistence.SubscriptionSyncRequestRepository;
import com.landy.core.subscription.infra.revenuecat.RevenueCatClient;
import com.landy.core.support.CoreJpaTest;
import com.landy.core.user.domain.entity.User;
import com.landy.core.user.domain.type.OAuthProvider;
import com.landy.core.user.domain.type.UserStatus;
import com.landy.core.user.implementation.UserReader;
import com.landy.core.user.infra.persistence.UserRepository;
import com.landy.core.user.infra.subscription.SubscriptionUserAccountAdapter;

/** 기존 CoreJpa context를 재사용해 실제 짧은 커밋·unique snapshot·탈퇴·늦은 apply를 검증한다. */
@CoreJpaTest
class SubscriptionSyncPersistenceTest {
    @Autowired
    UserRepository users;

    @Autowired
    SubscriptionSyncRequestRepository requests;

    @Autowired
    SubscriptionSyncReceiptRepository receipts;

    @Autowired
    StoreSubscriptionRepository subscriptions;

    @Autowired
    SubscriptionOwnershipOperationRepository operations;

    @Autowired
    PlatformTransactionManager transactions;

    @Autowired
    org.springframework.jdbc.core.JdbcTemplate jdb;

    SubscriptionSyncRecorder recorder;
    User oldUser;
    User newUser;
    String subscriptionId;

    @BeforeEach
    void setup() {
        oldUser = user();
        newUser = user();
        subscriptionId = "sub_" + UUID.randomUUID();
        recorder = recorder(CLOCK);
    }

    @Test
    void inflightRequestsCoalesceWhileSuccessfulClaimStillApplies() {
        recorder.request(oldUser.getUserId(), "purchase1");
        SubscriptionSyncClaim claim = recorder.claim(oldUser.getUserId(), SubscriptionEnvironment.PRODUCTION)
                .claim();
        recorder.request(oldUser.getUserId(), "purchase2");
        recorder.request(oldUser.getUserId(), "purchase3");
        assertThat(recorder.apply(claim, List.of(snapshot(oldUser))).applied()).isTrue();
        SubscriptionSyncRequest row = queue(oldUser);
        assertThat(row.getRequestedGeneration()).isEqualTo(claim.generation() + 1);
        assertThat(row.getAppliedGeneration()).isEqualTo(claim.generation());
        assertThat(row.getState()).isEqualTo(SubscriptionSyncState.PENDING);
        assertThat(store().hasAccess(NOW)).isTrue();
        assertThat(store().getPlan()).isEqualTo("ANNUAL");
        // 이미 처리한 key가 나중에 다시 와도 새 generation을 만들지 않는다.
        recorder.request(oldUser.getUserId(), "purchase1");
        assertThat(queue(oldUser).getRequestedGeneration()).isEqualTo(row.getRequestedGeneration());
    }

    @Test
    void transferInvalidatesOldClaimAndAtomicallyMovesSingleCurrentRow() {
        recorder.request(oldUser.getUserId(), null);
        SubscriptionSyncClaim oldClaim = recorder.claim(oldUser.getUserId(), SubscriptionEnvironment.PRODUCTION)
                .claim();
        subscriptions.save(snapshot(oldUser).toEntity(oldUser.getUserId(), SubscriptionEnvironment.PRODUCTION, 1));
        Long id = recorder.requestOwnership(
                SubscriptionEnvironment.PRODUCTION,
                List.of(newUser.getUserId(), oldUser.getUserId()),
                "restore_" + subscriptionId,
                null);
        SubscriptionOwnershipClaim group = recorder.claimOwnership(id);
        assertThat(recorder.apply(oldClaim, List.of(snapshot(oldUser))).applied())
                .isFalse();
        assertThat(recorder.applyOwnership(
                        group, Map.of(oldUser.getUserId(), List.of(), newUser.getUserId(), List.of(snapshot(newUser)))))
                .isTrue();
        assertThat(store().getUserId()).isEqualTo(newUser.getUserId());
        assertThat(subscriptions.findAllByUserIdAndEnvironment(oldUser.getUserId(), SubscriptionEnvironment.PRODUCTION))
                .isEmpty();
        assertThat(queue(oldUser).getState()).isEqualTo(SubscriptionSyncState.SUCCEEDED);
        assertThat(queue(newUser).getState()).isEqualTo(SubscriptionSyncState.SUCCEEDED);
        assertThat(recorder.apply(oldClaim, List.of(snapshot(oldUser))).applied())
                .isFalse();
        assertThat(store().getUserId()).isEqualTo(newUser.getUserId());
    }

    @Test
    void ordinarySyncCannotReparentAnotherAccountsSubscription() {
        subscriptions.save(snapshot(oldUser).toEntity(oldUser.getUserId(), SubscriptionEnvironment.PRODUCTION, 1));
        recorder.request(newUser.getUserId(), null);
        SubscriptionSyncClaim claim = recorder.claim(newUser.getUserId(), SubscriptionEnvironment.PRODUCTION)
                .claim();
        SubscriptionSyncRecorder.ApplyResult result = recorder.apply(claim, List.of(snapshot(newUser)));
        assertThat(result.applied()).isFalse();
        assertThat(result.conflictingUserIds()).containsExactly(oldUser.getUserId(), newUser.getUserId());
        assertThat(store().getUserId()).isEqualTo(oldUser.getUserId());
        assertThat(queue(newUser).getClaimToken()).isNull();
    }

    @Test
    void accountDeletionDuringGroupFetchDoesNotReviveOldAccountOrBlockExplicitRestore() {
        subscriptions.save(snapshot(oldUser).toEntity(oldUser.getUserId(), SubscriptionEnvironment.PRODUCTION, 1));
        Long id = recorder.requestOwnership(
                SubscriptionEnvironment.PRODUCTION,
                List.of(oldUser.getUserId(), newUser.getUserId()),
                "restore_deleted_" + subscriptionId,
                null);
        SubscriptionOwnershipClaim group = recorder.claimOwnership(id);
        new TransactionTemplate(transactions).executeWithoutResult(status -> {
            User locked = users.findByUserIdForUpdate(oldUser.getUserId()).orElseThrow();
            locked.markDeleted(LocalDateTime.ofInstant(NOW, ZoneOffset.UTC));
            requests.findForUpdate(oldUser.getUserId(), SubscriptionEnvironment.PRODUCTION)
                    .orElseThrow()
                    .stop();
            subscriptions
                    .findForUpdate(SubscriptionEnvironment.PRODUCTION, subscriptionId)
                    .orElseThrow()
                    .markDeleted(LocalDateTime.ofInstant(NOW, ZoneOffset.UTC));
        });
        assertThat(recorder.applyOwnership(
                        group,
                        Map.of(
                                oldUser.getUserId(),
                                List.of(snapshot(oldUser)),
                                newUser.getUserId(),
                                List.of(snapshot(newUser)))))
                .isTrue();
        assertThat(store().getUserId()).isEqualTo(newUser.getUserId());
        assertThat(store().isDeleted()).isFalse();
        assertThat(users.findById(oldUser.getUserId()).orElseThrow().isDeleted())
                .isTrue();
        assertThat(queue(oldUser).getState()).isEqualTo(SubscriptionSyncState.STOPPED);
        assertThat(queue(newUser).getState()).isEqualTo(SubscriptionSyncState.SUCCEEDED);
    }

    @Test
    void expiredClaimAndLateFailureCannotOverwriteReplacementWorker() {
        recorder.request(oldUser.getUserId(), null);
        SubscriptionSyncClaim stale = recorder.claim(oldUser.getUserId(), SubscriptionEnvironment.PRODUCTION)
                .claim();
        SubscriptionSyncRecorder later = recorder(Clock.offset(CLOCK, Duration.ofSeconds(121)));
        SubscriptionSyncClaim replacement = later.claim(oldUser.getUserId(), SubscriptionEnvironment.PRODUCTION)
                .claim();
        assertThat(later.apply(stale, List.of(snapshot(oldUser))).applied()).isFalse();
        later.fail(stale, "LATE_FAILURE", null);
        assertThat(queue(oldUser).getClaimToken()).isEqualTo(replacement.token());
        assertThat(later.apply(replacement, List.of(snapshot(oldUser))).applied())
                .isTrue();
        assertThat(queue(oldUser).getLastErrorCode()).isNull();
    }

    @Test
    void ambiguousProviderAliasIsQuarantinedWithoutFanOutOrOwnerRewrite() {
        subscriptions.save(snapshot(oldUser).toEntity(oldUser.getUserId(), SubscriptionEnvironment.PRODUCTION, 1));
        Long id = recorder.requestOwnership(
                SubscriptionEnvironment.PRODUCTION,
                List.of(oldUser.getUserId(), newUser.getUserId()),
                "alias_" + subscriptionId,
                null);
        SubscriptionOwnershipClaim group = recorder.claimOwnership(id);
        assertThat(recorder.applyOwnership(
                        group,
                        Map.of(
                                oldUser.getUserId(),
                                List.of(snapshot(oldUser)),
                                newUser.getUserId(),
                                List.of(snapshot(oldUser)))))
                .isFalse();
        assertThat(operations.findById(id).orElseThrow().getState()).isEqualTo("CONFLICT");
        assertThat(store().getUserId()).isEqualTo(oldUser.getUserId());
        assertThat(queue(newUser).getClaimToken()).isNull();
        assertThat(queue(oldUser).getClaimToken()).isNull();
    }

    @Test
    void providerHttpRunsBetweenActualCommittedClaimAndApplyTransactions() {
        RevenueCatClient client = mock(RevenueCatClient.class);
        when(client.fetch(eq(oldUser.getUserUuid()), eq(SubscriptionEnvironment.PRODUCTION), any()))
                .thenAnswer(invocation -> {
                    assertThat(TransactionSynchronizationManager.isActualTransactionActive())
                            .isFalse();
                    assertThat(queue(oldUser).getState()).isEqualTo(SubscriptionSyncState.PROCESSING);
                    return List.of(snapshot(oldUser));
                });
        SubscriptionSyncDispatcher dispatcher = new SubscriptionSyncDispatcher(recorder, client, properties(), CLOCK);
        assertThat(dispatcher.synchronize(oldUser.getUserId(), "paid").pending())
                .isFalse();
        assertThat(queue(oldUser).getState()).isEqualTo(SubscriptionSyncState.SUCCEEDED);
    }

    @Test
    void repeatedClientRequestsCannotBypassProviderBackoffWithNewKeys() {
        recorder.request(oldUser.getUserId(), "first");
        SubscriptionSyncClaim claim = recorder.claim(oldUser.getUserId(), SubscriptionEnvironment.PRODUCTION)
                .claim();
        recorder.fail(claim, "PROVIDER_HTTP_429", Duration.ofMinutes(5));
        recorder.request(oldUser.getUserId(), "another-untrusted-client-key");
        SubscriptionSyncRequest row = queue(oldUser);
        assertThat(row.getState()).isEqualTo(SubscriptionSyncState.RETRY);
        assertThat(row.getNextAttemptAt()).isEqualTo(NOW.plusSeconds(300));
        assertThat(recorder.claim(oldUser.getUserId(), SubscriptionEnvironment.PRODUCTION)
                        .claim())
                .isNull();
        RevenueCatClient client = mock(RevenueCatClient.class);
        SubscriptionSyncDispatcher dispatcher = new SubscriptionSyncDispatcher(recorder, client, properties(), CLOCK);
        assertThatThrownBy(() -> dispatcher.synchronize(oldUser.getUserId(), null))
                .isInstanceOf(com.landy.usecases.global.exception.BusinessException.class);
        verifyNoInteractions(client);
    }

    @Test
    void newTransferCanRunWhileAnOlderSameMemberOperationIsDeadInBackoff() {
        List<Long> members = List.of(oldUser.getUserId(), newUser.getUserId());
        Long deadId =
                recorder.requestOwnership(SubscriptionEnvironment.PRODUCTION, members, "dead_" + subscriptionId, null);
        SubscriptionOwnershipClaim dead = recorder.claimOwnership(deadId);
        // 원천 실패의 terminal 상태를 operation과 모든 member coordinator에 원자적으로 기록한다.
        new TransactionTemplate(transactions).executeWithoutResult(status -> {
            for (Long member : members)
                requests.findForUpdate(member, SubscriptionEnvironment.PRODUCTION)
                        .orElseThrow()
                        .fail(dead.token(), NOW, "PROVIDER_HTTP_503", NOW.plusSeconds(21600), 1);
            operations
                    .findForUpdate(deadId)
                    .orElseThrow()
                    .fail(dead.token(), NOW, "PROVIDER_HTTP_503", NOW.plusSeconds(21600), 1);
        });
        SubscriptionSyncRecorder.Work waiting = recorder.claim(oldUser.getUserId(), SubscriptionEnvironment.PRODUCTION);
        assertThat(waiting.claim()).isNull();
        assertThat(waiting.operationId()).isNull();
        Long readyId = recorder.requestOwnership(
                SubscriptionEnvironment.PRODUCTION, members, "new_transfer_" + subscriptionId, null);
        assertThat(recorder.claim(oldUser.getUserId(), SubscriptionEnvironment.PRODUCTION)
                        .operationId())
                .isEqualTo(readyId);
        SubscriptionOwnershipClaim ready = recorder.claimOwnership(readyId);
        assertThat(ready).isNotNull();
        assertThat(recorder.applyOwnership(
                        ready, Map.of(oldUser.getUserId(), List.of(), newUser.getUserId(), List.of(snapshot(newUser)))))
                .isTrue();
        assertThat(store().getUserId()).isEqualTo(newUser.getUserId());
        assertThat(operations.findById(deadId).orElseThrow().getState()).isEqualTo("DEAD");
    }

    @Test
    void conflictedOwnershipDoesNotBlockLaterSyncThatIncludesTheStoredOwner() {
        User storedOwner = user();
        subscriptions.save(
                snapshot(storedOwner).toEntity(storedOwner.getUserId(), SubscriptionEnvironment.PRODUCTION, 1));
        Long conflictedId = recorder.requestOwnership(
                SubscriptionEnvironment.PRODUCTION,
                List.of(oldUser.getUserId(), newUser.getUserId()),
                "outside_" + subscriptionId,
                null);
        SubscriptionOwnershipClaim group = recorder.claimOwnership(conflictedId);
        assertThat(recorder.applyOwnership(
                        group, Map.of(oldUser.getUserId(), List.of(), newUser.getUserId(), List.of(snapshot(newUser)))))
                .isFalse();
        assertThat(operations.findById(conflictedId).orElseThrow().getState()).isEqualTo("CONFLICT");
        // 저장 소유자가 확정된 충돌이므로 구성원 행은 격리 대기 없이 바로 다시 열린다. 실제 결제자가 6시간 동안
        // 503과 UNKNOWN에 머물지 않는다.
        assertThat(queue(oldUser).getState()).isEqualTo(SubscriptionSyncState.PENDING);
        assertThat(queue(newUser).getState()).isEqualTo(SubscriptionSyncState.PENDING);
        assertThat(recorder.failed(newUser.getUserId(), List.of(SubscriptionEnvironment.PRODUCTION)))
                .isFalse();

        // 격리 기록이 남아도 같은 시각의 일반 재확인이 그룹 밖 소유자를 포함한 새 귀속 작업을 만든다.
        SubscriptionSyncClaim ordinary = recorder.claim(newUser.getUserId(), SubscriptionEnvironment.PRODUCTION)
                .claim();
        assertThat(ordinary).isNotNull();
        SubscriptionSyncRecorder.ApplyResult result = recorder.apply(ordinary, List.of(snapshot(newUser)));
        assertThat(result.conflictingUserIds()).containsExactlyInAnyOrder(storedOwner.getUserId(), newUser.getUserId());
        Long resolvingId = recorder.requestOwnership(
                SubscriptionEnvironment.PRODUCTION, result.conflictingUserIds(), "resolve_" + subscriptionId, null);
        SubscriptionOwnershipClaim resolving = recorder.claimOwnership(resolvingId);
        assertThat(recorder.applyOwnership(
                        resolving,
                        Map.of(storedOwner.getUserId(), List.of(), newUser.getUserId(), List.of(snapshot(newUser)))))
                .isTrue();
        assertThat(store().getUserId()).isEqualTo(newUser.getUserId());
    }

    @Test
    void keylessRecheckRightAfterASuccessfulVerificationAnswersFromTheStoredStateWithoutAnotherFetch() {
        recorder.request(oldUser.getUserId(), null);
        SubscriptionSyncClaim claim = recorder.claim(oldUser.getUserId(), SubscriptionEnvironment.PRODUCTION)
                .claim();
        assertThat(recorder.apply(claim, List.of(snapshot(oldUser))).applied()).isTrue();
        assertThat(queue(oldUser).getState()).isEqualTo(SubscriptionSyncState.SUCCEEDED);

        // 세션 동기화·상태 재확인 버튼의 반복은 공용 원천 조회 한도를 소모하지 않는다.
        recorder.request(oldUser.getUserId(), null);
        assertThat(queue(oldUser).getState()).isEqualTo(SubscriptionSyncState.SUCCEEDED);
        assertThat(recorder.claim(oldUser.getUserId(), SubscriptionEnvironment.PRODUCTION)
                        .claim())
                .isNull();

        // 결제·복원 키는 간격과 무관하게 바로 다시 확인한다.
        recorder.request(oldUser.getUserId(), "purchase-after-success");
        assertThat(queue(oldUser).getState()).isEqualTo(SubscriptionSyncState.PENDING);
        SubscriptionSyncClaim again = recorder.claim(oldUser.getUserId(), SubscriptionEnvironment.PRODUCTION)
                .claim();
        assertThat(recorder.apply(again, List.of(snapshot(oldUser))).applied()).isTrue();

        // 간격이 지나면 일반 재확인도 다시 원천을 조회한다.
        SubscriptionSyncRecorder later = recorder(Clock.offset(CLOCK, SubscriptionSyncRecorder.USER_RECHECK_INTERVAL));
        later.request(oldUser.getUserId(), null);
        assertThat(queue(oldUser).getState()).isEqualTo(SubscriptionSyncState.PENDING);
    }

    @Test
    void burstOfFreshRequestKeysStopsReopeningTheRowUntilAMinutePasses() {
        for (int index = 0; index < SubscriptionSyncRecorder.USER_REQUEST_KEYS_PER_MINUTE; index++) {
            recorder.request(oldUser.getUserId(), "burst-" + index);
            assertThat(queue(oldUser).getState()).isEqualTo(SubscriptionSyncState.PENDING);
            SubscriptionSyncClaim claim = recorder.claim(oldUser.getUserId(), SubscriptionEnvironment.PRODUCTION)
                    .claim();
            assertThat(recorder.apply(claim, List.of(snapshot(oldUser))).applied())
                    .isTrue();
        }
        // 1분 안의 일곱 번째 새 키는 영수증만 남기고 현재 상태로 응답한다. 실제 결제·복원은 키를 한두 개만 쓴다.
        recorder.request(oldUser.getUserId(), "burst-extra");
        assertThat(queue(oldUser).getState()).isEqualTo(SubscriptionSyncState.SUCCEEDED);
        assertThat(receipts.findByUserIdAndEnvironmentAndRequestKey(
                        oldUser.getUserId(), SubscriptionEnvironment.PRODUCTION, "burst-extra"))
                .isPresent();

        // 영수증이 1분보다 오래되면 새 키가 다시 원천 확인을 연다. 감사 시각은 Recorder의 Clock 기준이다.
        jdb(oldUser.getUserId(), LocalDateTime.ofInstant(NOW, ZoneOffset.UTC).minusMinutes(2));
        recorder.request(oldUser.getUserId(), "after-a-minute");
        assertThat(queue(oldUser).getState()).isEqualTo(SubscriptionSyncState.PENDING);
    }

    private void jdb(Long userId, LocalDateTime createdAt) {
        jdb.update("update subscription_sync_receipts set created_at = ? where user_id = ?", createdAt, userId);
    }

    @Test
    void reconciliationKeepsFailureCountSoProviderBackoffGrows() {
        recorder.request(oldUser.getUserId(), null);
        SubscriptionSyncClaim first = recorder.claim(oldUser.getUserId(), SubscriptionEnvironment.PRODUCTION)
                .claim();
        recorder.fail(first, "PROVIDER_HTTP_503", null);

        SubscriptionSyncRecorder later = recorder(Clock.offset(CLOCK, Duration.ofMinutes(5)));
        later.requestReconciliation(oldUser.getUserId());
        SubscriptionSyncClaim second = later.claim(oldUser.getUserId(), SubscriptionEnvironment.PRODUCTION)
                .claim();
        assertThat(second.attempts()).isEqualTo(1);
        later.fail(second, "PROVIDER_HTTP_503", null);

        SubscriptionSyncRequest row = queue(oldUser);
        assertThat(row.getAttempts()).isEqualTo(2);
        // 두 번째 실패는 첫 단계(60초)가 아니라 두 배 이상의 대기를 받는다.
        assertThat(row.getNextAttemptAt())
                .isAfterOrEqualTo(NOW.plus(Duration.ofMinutes(5)).plusSeconds(120));
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = "next-client-attempt")
    void clientRetryKeepsFailureCountAndBackoffUntilTheProviderRecovers(String requestKey) {
        recorder.request(oldUser.getUserId(), "initial-purchase");
        SubscriptionSyncClaim first = recorder.claim(oldUser.getUserId(), SubscriptionEnvironment.PRODUCTION)
                .claim();
        recorder.fail(first, "ACCESS_BOUND_UNVERIFIED", Duration.ofSeconds(60));

        Clock retryClock = Clock.offset(CLOCK, Duration.ofSeconds(60));
        SubscriptionSyncRecorder later = recorder(retryClock);
        later.request(oldUser.getUserId(), requestKey);
        SubscriptionSyncClaim second = later.claim(oldUser.getUserId(), SubscriptionEnvironment.PRODUCTION)
                .claim();
        assertThat(second.attempts()).isEqualTo(1);
        later.fail(second, "ACCESS_BOUND_UNVERIFIED", null);

        SubscriptionSyncRequest retry = queue(oldUser);
        assertThat(retry.getAttempts()).isEqualTo(2);
        assertThat(retry.getNextAttemptAt())
                .isAfterOrEqualTo(retryClock.instant().plusSeconds(120));

        SubscriptionSyncRecorder recovered = recorder(Clock.fixed(retry.getNextAttemptAt(), ZoneOffset.UTC));
        recovered.request(oldUser.getUserId(), null);
        SubscriptionSyncClaim last = recovered
                .claim(oldUser.getUserId(), SubscriptionEnvironment.PRODUCTION)
                .claim();
        assertThat(recovered.apply(last, List.of()).applied()).isTrue();
        assertThat(queue(oldUser).getState()).isEqualTo(SubscriptionSyncState.SUCCEEDED);
        assertThat(queue(oldUser).getAttempts()).isZero();
        assertThat(queue(oldUser).getLastErrorCode()).isNull();
    }

    @Test
    void subscriptionWhoseProductLeftTheCatalogKeepsAccessAndPurchaseTimeProductInfo() {
        recorder.request(oldUser.getUserId(), null);
        SubscriptionSyncClaim first = recorder.claim(oldUser.getUserId(), SubscriptionEnvironment.PRODUCTION)
                .claim();
        assertThat(recorder.apply(first, List.of(snapshot(oldUser))).applied()).isTrue();

        // 카탈로그에서 상품이 빠진 뒤의 일반 재확인이다. 성공 직후 간격이 지난 시각에 다시 조회한다.
        SubscriptionSyncRecorder later = recorder(Clock.offset(CLOCK, SubscriptionSyncRecorder.USER_RECHECK_INTERVAL));
        later.request(oldUser.getUserId(), null);
        SubscriptionSyncClaim afterRemoval = later.claim(oldUser.getUserId(), SubscriptionEnvironment.PRODUCTION)
                .claim();
        assertThat(later.apply(afterRemoval, List.of(uncataloged(snapshot(oldUser))))
                        .applied())
                .isTrue();

        assertThat(store().hasAccess(NOW)).isTrue();
        assertThat(store().getPlan()).isEqualTo("ANNUAL");
        assertThat(store().getProductIdentifier()).isEqualTo("landy_pro:annual");
    }

    @Test
    void neverCatalogedProSubscriptionIsStoredWithoutGuessingItsPlan() {
        recorder.request(newUser.getUserId(), null);
        SubscriptionSyncClaim claim = recorder.claim(newUser.getUserId(), SubscriptionEnvironment.PRODUCTION)
                .claim();
        assertThat(recorder.apply(claim, List.of(uncataloged(snapshot(newUser))))
                        .applied())
                .isTrue();

        assertThat(store().hasAccess(NOW)).isTrue();
        assertThat(store().getPlan()).isNull();
        assertThat(store().getProductIdentifier()).isNull();
    }

    /** 카탈로그에서 빠진 상품의 원천 조회 결과처럼 SKU·요금제 확인 값만 비운다. */
    private static SubscriptionSnapshot uncataloged(SubscriptionSnapshot cataloged) {
        return new SubscriptionSnapshot(
                cataloged.subscriptionId(),
                cataloged.customerId(),
                cataloged.productId(),
                null,
                null,
                cataloged.store(),
                cataloged.status(),
                cataloged.givesAccess(),
                cataloged.autoRenewalStatus(),
                cataloged.currentPeriodEnd(),
                cataloged.accessEnd(),
                cataloged.verifiedAccessUntil(),
                cataloged.managementUrl(),
                cataloged.fetchedAt());
    }

    private User user() {
        return users.save(User.builder()
                .email(UUID.randomUUID() + "@test.example")
                .provider(OAuthProvider.GOOGLE)
                .userStatus(UserStatus.VERIFIED)
                .build());
    }

    private StoreSubscription store() {
        return subscriptions.findAll().stream()
                .filter(s -> s.getRevenuecatSubscriptionId().equals(subscriptionId))
                .findFirst()
                .orElseThrow();
    }

    private SubscriptionSyncRequest queue(User user) {
        return requests.findAllByUserId(user.getUserId()).stream()
                .filter(row -> row.getEnvironment() == SubscriptionEnvironment.PRODUCTION)
                .findFirst()
                .orElseThrow();
    }

    private SubscriptionSnapshot snapshot(User owner) {
        return new SubscriptionSnapshot(
                subscriptionId,
                owner.getUserUuid(),
                "prod_annual",
                "landy_pro:annual",
                "ANNUAL",
                "PLAY_STORE",
                "ACTIVE",
                true,
                "WILL_NOT_RENEW",
                NOW.plusSeconds(3600),
                NOW.plusSeconds(3600),
                null,
                null,
                NOW);
    }

    private SubscriptionSyncRecorder recorder(Clock clock) {
        SubscriptionSyncRecorder target = new SubscriptionSyncRecorder(
                new SubscriptionUserAccountAdapter(new UserReader(users), users),
                requests,
                receipts,
                subscriptions,
                operations,
                properties(),
                clock);
        ProxyFactory proxy = new ProxyFactory(target);
        proxy.setProxyTargetClass(true);
        proxy.addAdvice(new TransactionInterceptor(transactions, new AnnotationTransactionAttributeSource()));
        return (SubscriptionSyncRecorder) proxy.getProxy();
    }
}
