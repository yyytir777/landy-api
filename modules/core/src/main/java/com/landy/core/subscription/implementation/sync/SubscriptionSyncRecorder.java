package com.landy.core.subscription.implementation.sync;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.UUID;

import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import lombok.RequiredArgsConstructor;

import com.landy.core.subscription.domain.entity.StoreSubscription;
import com.landy.core.subscription.domain.entity.SubscriptionOwnershipOperation;
import com.landy.core.subscription.domain.entity.SubscriptionSyncReceipt;
import com.landy.core.subscription.domain.entity.SubscriptionSyncRequest;
import com.landy.core.subscription.domain.type.SubscriptionEnvironment;
import com.landy.core.subscription.domain.type.SubscriptionSyncState;
import com.landy.core.subscription.implementation.port.SubscriptionAccountPort;
import com.landy.core.subscription.implementation.port.SubscriptionAccountPort.Account;
import com.landy.core.subscription.infra.persistence.StoreSubscriptionRepository;
import com.landy.core.subscription.infra.persistence.SubscriptionOwnershipOperationRepository;
import com.landy.core.subscription.infra.persistence.SubscriptionSyncReceiptRepository;
import com.landy.core.subscription.infra.persistence.SubscriptionSyncRequestRepository;
import com.landy.core.subscription.infra.revenuecat.RevenueCatProperties;
import com.landy.usecases.global.exception.BusinessException;
import com.landy.usecases.global.exception.ErrorCode;

/**
 * 요청·선점·결과를 각각 짧게 커밋한다. Dispatcher는 이 빈의 커밋 사이에서만 HTTP를 호출한다.
 * 사용자 잠금은 탈퇴와 같은 순서이며, 두 계정 귀속 변경은 정렬한 모든 사용자 잠금 뒤에 수행한다.
 */
@Component
@RequiredArgsConstructor
public class SubscriptionSyncRecorder {

    /** 사용자 일반 재확인이 성공 직후 원천을 다시 조회하지 않는 최소 간격. 웹훅·배치·귀속 작업에는 적용하지 않는다. */
    static final Duration USER_RECHECK_INTERVAL = Duration.ofSeconds(10);
    /** 같은 계정·환경이 1분 안에 새로 제시할 수 있는 요청 키 수. 실제 결제·복원은 키를 한두 개만 쓴다. */
    static final int USER_REQUEST_KEYS_PER_MINUTE = 6;

    private final SubscriptionAccountPort subscriptionAccountPort;
    private final SubscriptionSyncRequestRepository subscriptionSyncRequestRepository;
    private final SubscriptionSyncReceiptRepository subscriptionSyncReceiptRepository;
    private final StoreSubscriptionRepository storeSubscriptionRepository;
    private final SubscriptionOwnershipOperationRepository subscriptionOwnershipOperationRepository;
    private final RevenueCatProperties revenueCatProperties;
    private final Clock clock;

    @Transactional
    public List<SubscriptionEnvironment> request(Long userId, String requestKey) {
        Account account = subscriptionAccountPort.lockActive(userId);
        if (requestKey != null && (requestKey.isBlank() || requestKey.length() > 128))
            throw BusinessException.of(ErrorCode.INVALID_REQUEST);
        List<SubscriptionEnvironment> environments =
                revenueCatProperties.environmentsFor(account.userUuid(), account.reviewAccount());
        stopDisallowed(userId, environments);
        Instant now = clock.instant();
        for (SubscriptionEnvironment environment : environments) {
            if (requestKey != null
                    && subscriptionSyncReceiptRepository
                            .findByUserIdAndEnvironmentAndRequestKey(userId, environment, requestKey)
                            .isPresent()) continue;
            SubscriptionSyncRequest row = queue(userId, environment);
            row.reopenAllowed(now);
            // RETRY는 시한이 지나면 그대로 claim한다. 사용자 재시도도 배치와 같이 실패 횟수와 backoff를 보존한다.
            if (row.getState() != SubscriptionSyncState.RETRY
                    && shouldRequest(row, userId, environment, requestKey, now)) row.request(now);
            if (requestKey != null)
                subscriptionSyncReceiptRepository.save(
                        new SubscriptionSyncReceipt(userId, environment, requestKey, row.getRequestedGeneration()));
        }
        return environments;
    }

    /**
     * 사용자 재요청 키는 결제 증거가 아니다. 반복 POST가 provider backoff를 우회하지 못하게 하고, 성공 직후의 일반 재확인과
     * 1분 안에 쏟아지는 새 키는 서버 공용 원천 조회 한도를 소모하지 않도록 현재 상태로 응답한다. 실제 결제 반영은 웹훅과
     * 배치가 즉시 처리하므로 결제·복원 키 한두 개의 확인은 그대로 즉시 이뤄진다.
     */
    private boolean shouldRequest(
            SubscriptionSyncRequest row,
            Long userId,
            SubscriptionEnvironment environment,
            String requestKey,
            Instant now) {
        if ((row.getState() == SubscriptionSyncState.RETRY || row.getState() == SubscriptionSyncState.DEAD)
                && now.isBefore(row.getNextAttemptAt())) return false;
        if (row.getState() != SubscriptionSyncState.SUCCEEDED) return true;
        if (requestKey == null) {
            return row.getLastSuccessAt() == null
                    || !now.isBefore(row.getLastSuccessAt().plus(USER_RECHECK_INTERVAL));
        }
        return subscriptionSyncReceiptRepository.countByUserIdAndEnvironmentAndCreatedAtAfter(
                        userId, environment, LocalDateTime.now(clock).minusMinutes(1))
                < USER_REQUEST_KEYS_PER_MINUTE;
    }

    @Transactional
    public List<SubscriptionEnvironment> requestReconciliation(Long userId) {
        Optional<Account> found = subscriptionAccountPort.lockIncludingDeleted(userId);
        if (found.isEmpty() || !found.get().active()) return List.of();
        Account account = found.get();
        List<SubscriptionEnvironment> environments =
                revenueCatProperties.environmentsFor(account.userUuid(), account.reviewAccount());
        stopDisallowed(userId, environments);
        Instant now = clock.instant();
        for (SubscriptionEnvironment environment : environments) {
            SubscriptionSyncRequest row = queue(userId, environment);
            row.reopenAllowed(now);
            if (row.getState() == SubscriptionSyncState.PROCESSING) continue;
            if ((row.getState() == SubscriptionSyncState.RETRY || row.getState() == SubscriptionSyncState.DEAD)
                    && now.isBefore(row.getNextAttemptAt())) continue;
            // 시한이 지난 RETRY는 그대로 claim한다. 다시 요청하면 실패 횟수가 0으로 돌아가 backoff와 DEAD 판정이
            // 첫 단계에 머물고, 지속 실패 계정을 배치 주기마다 원천에 다시 조회한다.
            if (row.getState() != SubscriptionSyncState.RETRY) row.request(now);
            for (SubscriptionOwnershipOperation operation : openOperations(userId, environment)) {
                // RETRY 작업도 시한이 지나면 claim할 수 있으므로 장기 대기 중인 DEAD만 다시 연다.
                if ("DEAD".equals(operation.getState()) && !now.isBefore(operation.getNextAttemptAt()))
                    operation.reopen(now);
            }
        }
        return environments;
    }

    @Transactional(readOnly = true)
    public boolean pending(Long userId, List<SubscriptionEnvironment> environments) {
        return subscriptionSyncRequestRepository.findAllByUserId(userId).stream()
                .filter(r -> environments.contains(r.getEnvironment()))
                .anyMatch(r -> r.getState() != SubscriptionSyncState.SUCCEEDED
                        && r.getState() != SubscriptionSyncState.STOPPED);
    }

    @Transactional(readOnly = true)
    public boolean failed(Long userId, List<SubscriptionEnvironment> environments) {
        return subscriptionSyncRequestRepository.findAllByUserId(userId).stream()
                .filter(r -> environments.contains(r.getEnvironment()))
                .anyMatch(
                        r -> r.getState() == SubscriptionSyncState.RETRY || r.getState() == SubscriptionSyncState.DEAD);
    }

    @Transactional
    public Work claim(Long userId, SubscriptionEnvironment environment) {
        Optional<Account> found = subscriptionAccountPort.lockIncludingDeleted(userId);
        if (found.isEmpty() || !found.get().active()) return Work.none();
        Account account = found.get();
        SubscriptionSyncRequest row = subscriptionSyncRequestRepository
                .findForUpdate(userId, environment)
                .orElse(null);
        if (row == null) return Work.none();
        if (!revenueCatProperties.allows(account.userUuid(), account.reviewAccount(), environment)) {
            row.stop();
            return Work.none();
        }
        List<SubscriptionOwnershipOperation> open = openOperations(userId, environment);
        Instant now = clock.instant();
        if (!open.isEmpty()) {
            // 같은 계정의 예전 DEAD/backoff 작업이 뒤에 들어온 새 TRANSFER를 가리지 않게 한다.
            Optional<SubscriptionOwnershipOperation> claimable =
                    open.stream().filter(operation -> operation.canClaim(now)).findFirst();
            if (claimable.isPresent()) return new Work(null, claimable.get().getSubscriptionOwnershipOperationId());
            // 스스로 다시 실행될 작업이 있으면 그 결과를 기다린다. DEAD만 남았으면 일반 재확인을 막지 않는다.
            // 일반 적용은 남의 귀속을 바꾸지 않고 충돌하면 현재 소유자를 포함한 새 작업을 만들기 때문이다.
            if (open.stream().anyMatch(operation -> !"DEAD".equals(operation.getState()))) return Work.none();
        }
        if (!row.canClaim(now) || row.getGroupOperationId() != null) return Work.none();
        UUID token = UUID.randomUUID();
        row.claim(token, null, now, revenueCatProperties.claimLease());
        return new Work(
                new SubscriptionSyncClaim(
                        userId, account.userUuid(), environment, token, row.getClaimedGeneration(), row.getAttempts()),
                null);
    }

    /** owner 충돌은 현재 TX에서 귀속/스냅샷을 바꾸지 않고, 다음 정렬 잠금 작업으로 넘긴다. */
    @Transactional
    public ApplyResult apply(SubscriptionSyncClaim claim, List<SubscriptionSnapshot> snapshots) {
        Optional<Account> account = subscriptionAccountPort.lockIncludingDeleted(claim.userId());
        SubscriptionSyncRequest row = subscriptionSyncRequestRepository
                .findForUpdate(claim.userId(), claim.environment())
                .orElse(null);
        Instant now = clock.instant();
        if (row == null || !row.ownsClaim(claim.token(), now)) return new ApplyResult(false, List.of());
        if (account.isEmpty() || !account.get().active()) {
            row.stop();
            return new ApplyResult(false, List.of());
        }
        if (!revenueCatProperties.allows(
                account.get().userUuid(), account.get().reviewAccount(), claim.environment())) {
            row.stop();
            return new ApplyResult(false, List.of());
        }
        Set<Long> conflict = new TreeSet<>();
        List<StoreSubscription> locked = new ArrayList<>();
        for (SubscriptionSnapshot snapshot : snapshots.stream()
                .sorted(Comparator.comparing(SubscriptionSnapshot::subscriptionId))
                .toList()) {
            if (!claim.userUuid().equals(snapshot.customerId())) {
                Account actual = subscriptionAccountPort
                        .findByUuidIncludingDeleted(snapshot.customerId())
                        .orElseThrow(() -> new SubscriptionVerificationException("UNKNOWN_CANONICAL_CUSTOMER"));
                conflict.add(actual.userId());
            }
            StoreSubscription existing = storeSubscriptionRepository
                    .findForUpdate(claim.environment(), snapshot.subscriptionId())
                    .orElse(null);
            locked.add(existing);
            if (existing != null && !existing.getUserId().equals(claim.userId())) conflict.add(existing.getUserId());
        }
        if (!conflict.isEmpty()) {
            conflict.add(claim.userId());
            row.yieldToOwnership(claim.token(), now);
            return new ApplyResult(false, List.copyOf(conflict));
        }
        Set<String> present = new HashSet<>();
        List<SubscriptionSnapshot> sorted = snapshots.stream()
                .sorted(Comparator.comparing(SubscriptionSnapshot::subscriptionId))
                .toList();
        for (int index = 0; index < sorted.size(); index++) {
            SubscriptionSnapshot snapshot = sorted.get(index);
            StoreSubscription fresh = snapshot.toEntity(claim.userId(), claim.environment(), claim.generation());
            StoreSubscription existing = locked.get(index);
            if (existing == null) storeSubscriptionRepository.save(fresh);
            else existing.applyVerified(fresh, false);
            present.add(snapshot.subscriptionId());
        }
        storeSubscriptionRepository.findAllByUserIdAndEnvironment(claim.userId(), claim.environment()).stream()
                .filter(s -> !s.isDeleted() && !present.contains(s.getRevenuecatSubscriptionId()))
                .forEach(s -> s.markAbsent(now, claim.generation()));
        row.complete(claim.token(), claim.generation(), now);
        return new ApplyResult(true, List.of());
    }

    @Transactional
    public void fail(SubscriptionSyncClaim claim, String code, Duration retryAfter) {
        subscriptionAccountPort.lockIncludingDeleted(claim.userId());
        subscriptionSyncRequestRepository
                .findForUpdate(claim.userId(), claim.environment())
                .ifPresent(r -> r.fail(
                        claim.token(),
                        clock.instant(),
                        code,
                        retryAt(claim.attempts(), retryAfter),
                        revenueCatProperties.maxAttempts()));
    }

    @Transactional
    public Long requestOwnership(
            SubscriptionEnvironment environment, List<Long> userIds, String dedupKey, Long eventId) {
        List<Account> members = lockAccounts(userIds);
        SubscriptionOwnershipOperation operation = subscriptionOwnershipOperationRepository
                .findByEnvironmentAndDedupKey(environment, dedupKey)
                .orElseGet(() -> subscriptionOwnershipOperationRepository.save(SubscriptionOwnershipOperation.pending(
                        environment, dedupKey, userIds, eventId, clock.instant())));
        for (Account member : members) {
            if (!member.active()
                    || !revenueCatProperties.allows(member.userUuid(), member.reviewAccount(), environment)) continue;
            SubscriptionSyncRequest row = queue(member.userId(), environment);
            row.reopenAllowed(clock.instant());
            row.request(clock.instant());
        }
        return operation.getSubscriptionOwnershipOperationId();
    }

    @Transactional
    public SubscriptionOwnershipClaim claimOwnership(Long operationId) {
        SubscriptionOwnershipOperation hint =
                subscriptionOwnershipOperationRepository.findById(operationId).orElse(null);
        if (hint == null) return null;
        List<Account> members = lockAccounts(hint.members());
        SubscriptionOwnershipOperation operation = subscriptionOwnershipOperationRepository
                .findForUpdate(operationId)
                .orElseThrow();
        Instant now = clock.instant();
        if (!operation.canClaim(now)) return null;
        UUID token = UUID.randomUUID();
        Map<Long, Long> generations = new LinkedHashMap<>();
        List<SubscriptionSyncRequest> rows = new ArrayList<>();
        for (Account member : members) {
            if (!member.active()) continue; // tombstone owner는 부활시키지 않는다.
            if (!revenueCatProperties.allows(member.userUuid(), member.reviewAccount(), operation.getEnvironment()))
                continue;
            SubscriptionSyncRequest row = queue(member.userId(), operation.getEnvironment());
            if (row.getGroupOperationId() != null
                    && !operationId.equals(row.getGroupOperationId())
                    && row.getLeaseUntil() != null
                    && now.isBefore(row.getLeaseUntil())) return null;
            rows.add(row);
        }
        if (rows.isEmpty()) {
            operation.stop();
            return null;
        }
        // 기존 일반 claim과 만료된 같은 그룹 claim을 한 트랜잭션에서 모두 무효화한다.
        for (SubscriptionSyncRequest row : rows) {
            row.reopenAllowed(now);
            row.claim(token, operationId, now, revenueCatProperties.claimLease());
            generations.put(row.getUserId(), row.getClaimedGeneration());
        }
        operation.claim(token, now, revenueCatProperties.claimLease());
        return new SubscriptionOwnershipClaim(
                operationId,
                operation.getEnvironment(),
                token,
                List.copyOf(members),
                Map.copyOf(generations),
                operation.getAttempts());
    }

    @Transactional
    public boolean applyOwnership(SubscriptionOwnershipClaim claim, Map<Long, List<SubscriptionSnapshot>> snapshots) {
        List<Account> members =
                lockAccounts(claim.accounts().stream().map(Account::userId).toList());
        SubscriptionOwnershipOperation operation = subscriptionOwnershipOperationRepository
                .findForUpdate(claim.operationId())
                .orElseThrow();
        Instant now = clock.instant();
        if (!operation.ownsClaim(claim.token(), now)) return false;
        Map<Long, SubscriptionSyncRequest> rows = groupRows(claim, members, now);
        if (rows == null) return false;
        Map<String, StoreSubscription> verified = new TreeMap<>();
        for (Account member : members) {
            if (!member.active() || !rows.containsKey(member.userId())) continue;
            for (SubscriptionSnapshot snapshot : snapshots.getOrDefault(member.userId(), List.of())) {
                if (!member.userUuid().equals(snapshot.customerId())
                        || verified.containsKey(snapshot.subscriptionId())) {
                    conflictGroup(operation, claim, rows, now, "AMBIGUOUS_CANONICAL_OWNER");
                    return false;
                }
                verified.put(
                        snapshot.subscriptionId(),
                        snapshot.toEntity(
                                member.userId(),
                                claim.environment(),
                                claim.generations().get(member.userId())));
            }
        }
        Map<String, StoreSubscription> existing = new HashMap<>();
        Map<String, Long> previousOwners = new HashMap<>();
        Set<Long> memberIds = new HashSet<>(operation.members());
        for (Map.Entry<String, StoreSubscription> entry : verified.entrySet()) {
            StoreSubscription stored = storeSubscriptionRepository
                    .findForUpdate(claim.environment(), entry.getKey())
                    .orElse(null);
            if (stored != null && !memberIds.contains(stored.getUserId())) {
                // 저장 소유자가 확정된 결정적 충돌이다. 구성원 행을 바로 다시 열어 다음 일반 재확인이 저장 소유자를 포함한
                // 새 귀속 작업을 만들게 한다. 원천 응답 자체가 모호한 경우와 달리 격리 대기가 필요 없다.
                rows.values().forEach(r -> r.yieldToOwnership(claim.token(), now));
                operation.conflict(claim.token(), now, "OWNER_OUTSIDE_GROUP");
                return false;
            }
            existing.put(entry.getKey(), stored);
            previousOwners.put(entry.getKey(), stored == null ? null : stored.getUserId());
        }
        for (Map.Entry<String, StoreSubscription> entry : verified.entrySet()) {
            StoreSubscription stored = existing.get(entry.getKey());
            if (stored == null) storeSubscriptionRepository.save(entry.getValue());
            else stored.applyVerified(entry.getValue(), true);
        }
        for (Account member : members) {
            if (!member.active() || !rows.containsKey(member.userId())) continue;
            long generation = claim.generations().getOrDefault(member.userId(), 0L);
            storeSubscriptionRepository.findAllByUserIdAndEnvironment(member.userId(), claim.environment()).stream()
                    .filter(s -> !s.isDeleted() && !verified.containsKey(s.getRevenuecatSubscriptionId()))
                    .forEach(s -> s.markAbsent(now, generation));
        }
        rows.forEach(
                (id, row) -> row.complete(claim.token(), claim.generations().get(id), now));
        String result = verified.entrySet().stream()
                .map(e -> e.getKey() + ":" + previousOwners.get(e.getKey()) + "->"
                        + e.getValue().getUserId())
                .collect(java.util.stream.Collectors.joining(","));
        operation.complete(claim.token(), now, result);
        return true;
    }

    @Transactional
    public void failOwnership(SubscriptionOwnershipClaim claim, String code, Duration retryAfter) {
        List<Account> members =
                lockAccounts(claim.accounts().stream().map(Account::userId).toList());
        SubscriptionOwnershipOperation operation = subscriptionOwnershipOperationRepository
                .findForUpdate(claim.operationId())
                .orElseThrow();
        Instant now = clock.instant();
        if (!operation.ownsClaim(claim.token(), now)) return;
        Instant retryAt = retryAt(claim.attempts(), retryAfter);
        for (Account member : members) {
            if (!member.active()) continue;
            subscriptionSyncRequestRepository
                    .findForUpdate(member.userId(), claim.environment())
                    .ifPresent(r -> r.fail(claim.token(), now, code, retryAt, revenueCatProperties.maxAttempts()));
        }
        operation.fail(claim.token(), now, code, retryAt, revenueCatProperties.maxAttempts());
    }

    private Map<Long, SubscriptionSyncRequest> groupRows(
            SubscriptionOwnershipClaim claim, List<Account> members, Instant now) {
        Map<Long, SubscriptionSyncRequest> result = new LinkedHashMap<>();
        for (Account member : members) {
            if (!member.active()) continue;
            SubscriptionSyncRequest row = subscriptionSyncRequestRepository
                    .findForUpdate(member.userId(), claim.environment())
                    .orElse(null);
            if (!revenueCatProperties.allows(member.userUuid(), member.reviewAccount(), claim.environment())) {
                if (row != null) row.stop();
                continue;
            }
            if (!claim.generations().containsKey(member.userId())
                    || row == null
                    || !row.ownsClaim(claim.token(), now)
                    || !claim.operationId().equals(row.getGroupOperationId())) return null;
            result.put(member.userId(), row);
        }
        return result;
    }

    private void conflictGroup(
            SubscriptionOwnershipOperation operation,
            SubscriptionOwnershipClaim claim,
            Map<Long, SubscriptionSyncRequest> rows,
            Instant now,
            String code) {
        rows.values()
                .forEach(r -> r.fail(
                        claim.token(), now, code, now.plus(Duration.ofHours(6)), revenueCatProperties.maxAttempts()));
        operation.conflict(claim.token(), now, code);
    }

    private List<Account> lockAccounts(List<Long> userIds) {
        List<Account> result = new ArrayList<>();
        for (Long id : userIds.stream().distinct().sorted().toList())
            subscriptionAccountPort.lockIncludingDeleted(id).ifPresent(result::add);
        return result;
    }

    private SubscriptionSyncRequest queue(Long userId, SubscriptionEnvironment environment) {
        return subscriptionSyncRequestRepository
                .findForUpdate(userId, environment)
                .orElseGet(() -> subscriptionSyncRequestRepository.save(
                        SubscriptionSyncRequest.pending(userId, environment, clock.instant())));
    }

    private List<SubscriptionOwnershipOperation> openOperations(Long userId, SubscriptionEnvironment environment) {
        String id = userId.toString();
        return subscriptionOwnershipOperationRepository.findOpenForMember(
                environment, id, id + ",%", "%," + id + ",%", "%," + id);
    }

    private void stopDisallowed(Long userId, List<SubscriptionEnvironment> allowed) {
        subscriptionSyncRequestRepository.findAllByUserId(userId).stream()
                .filter(r -> !allowed.contains(r.getEnvironment()))
                .forEach(SubscriptionSyncRequest::stop);
    }

    private Instant retryAt(int attempts, Duration provider) {
        long base = Math.min(21600, 60L << Math.min(attempts, 8));
        long jitter = java.util.concurrent.ThreadLocalRandom.current().nextLong(Math.max(1, base / 4));
        Duration retry = provider != null ? provider : Duration.ofSeconds(base + jitter);
        return clock.instant().plus(retry);
    }

    public record Work(SubscriptionSyncClaim claim, Long operationId) {

        static Work none() {
            return new Work(null, null);
        }
    }

    public record ApplyResult(boolean applied, List<Long> conflictingUserIds) {}
}
