package com.landy.core.subscription.implementation.sync;

import java.time.Clock;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;

import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

import com.landy.core.subscription.domain.entity.RevenueCatWebhookEvent;
import com.landy.core.subscription.domain.entity.SubscriptionSyncRequest;
import com.landy.core.subscription.domain.event.SubscriptionWebhookQueued;
import com.landy.core.subscription.implementation.port.SubscriptionAccountPort;
import com.landy.core.subscription.implementation.port.SubscriptionAccountPort.Account;
import com.landy.core.subscription.infra.persistence.RevenueCatWebhookEventRepository;
import com.landy.core.subscription.infra.persistence.SubscriptionSyncRequestRepository;
import com.landy.core.subscription.infra.revenuecat.RevenueCatProperties;

/** 인증된 inbox와 재조회 신호는 같은 트랜잭션에서 저장한다. 원문 attributes는 보관하지 않는다. */
@Component
@RequiredArgsConstructor
@Slf4j
public class RevenueCatWebhookRecorder {

    private final RevenueCatWebhookEventRepository revenueCatWebhookEventRepository;
    private final SubscriptionAccountPort subscriptionAccountPort;
    private final SubscriptionSyncRequestRepository subscriptionSyncRequestRepository;
    private final SubscriptionSyncRecorder subscriptionSyncRecorder;
    private final RevenueCatProperties revenueCatProperties;
    private final ApplicationEventPublisher applicationEventPublisher;
    private final Clock clock;

    @Transactional
    public void record(IncomingSubscriptionWebhook input) {
        List<Account> targets = input.targetUuids().stream()
                .map(subscriptionAccountPort::findByUuidIncludingDeleted)
                .flatMap(Optional::stream)
                .sorted(Comparator.comparing(Account::userId))
                .toList();
        // 먼저 user-first 잠금: 탈퇴 뒤 webhook이 개인정보 원문을 다시 적재하거나 claim을 되살리지 않는다.
        List<Account> locked = new ArrayList<>();
        for (Account target : targets)
            subscriptionAccountPort.lockIncludingDeleted(target.userId()).ifPresent(locked::add);
        Optional<RevenueCatWebhookEvent> old = revenueCatWebhookEventRepository.findByProjectIdAndEventId(
                revenueCatProperties.projectId(), input.eventId());
        if (old.isPresent()) {
            if (!old.get().getPayloadHash().equals(input.payloadHash())) {
                old.get().markConflict("EVENT_HASH_MISMATCH");
                log.warn("RevenueCat 중복 이벤트 내용 불일치");
            }
            return;
        }
        List<Account> allowed = locked.stream()
                .filter(a ->
                        a.active() && revenueCatProperties.allows(a.userUuid(), a.reviewAccount(), input.environment()))
                .toList();
        boolean appAllowed = input.transfer() && input.appId() == null
                || revenueCatProperties.allowsApp(input.environment(), input.appId());
        boolean ambiguousAlias = !input.transfer() && allowed.size() > 1;
        boolean ignored = input.ignored() || !appAllowed || allowed.isEmpty();
        String state = ambiguousAlias ? "CONFLICT" : ignored ? "IGNORED" : "QUEUED";
        String targetIds =
                locked.stream().map(a -> a.userId().toString()).collect(java.util.stream.Collectors.joining(","));
        RevenueCatWebhookEvent stored = revenueCatWebhookEventRepository.saveAndFlush(RevenueCatWebhookEvent.builder()
                .projectId(revenueCatProperties.projectId())
                .eventId(input.eventId())
                .environment(input.environment())
                .appId(input.appId())
                .eventType(input.eventType())
                .payloadHash(input.payloadHash())
                .rawPayload(locked.stream().anyMatch(a -> !a.active()) ? null : input.redactedPayload())
                .targetUserIds(targetIds)
                .state(state)
                .build());
        if (ambiguousAlias) {
            stored.markConflict("MULTIPLE_LANDY_ALIASES");
            log.warn("RevenueCat 계정 alias 귀속 검증 필요");
            return;
        }
        if (ignored) return;
        List<Long> activeIds = allowed.stream().map(Account::userId).toList();
        if (input.transfer() && locked.size() > 1) {
            subscriptionSyncRecorder.requestOwnership(
                    input.environment(),
                    locked.stream().map(Account::userId).toList(),
                    "webhook:" + stored.getRevenuecatWebhookEventId(),
                    stored.getRevenuecatWebhookEventId());
        } else {
            for (Account account : allowed) {
                SubscriptionSyncRequest row = subscriptionSyncRequestRepository
                        .findForUpdate(account.userId(), input.environment())
                        .orElseGet(() -> subscriptionSyncRequestRepository.save(SubscriptionSyncRequest.pending(
                                account.userId(), input.environment(), clock.instant())));
                row.reopenAllowed(clock.instant());
                row.request(clock.instant());
            }
        }
        applicationEventPublisher.publishEvent(new SubscriptionWebhookQueued(activeIds, input.environment()));
    }
}
