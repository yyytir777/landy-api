package com.landy.core.subscription.implementation.sync;

import java.time.Clock;
import java.time.Instant;
import java.util.Collection;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import javax.sql.DataSource;

import jakarta.persistence.EntityManagerFactory;

import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

import com.landy.core.subscription.domain.type.SubscriptionEnvironment;
import com.landy.core.subscription.implementation.port.SubscriptionAccountPort.Account;
import com.landy.core.subscription.infra.revenuecat.RevenueCatClient;
import com.landy.core.subscription.infra.revenuecat.RevenueCatProperties;
import com.landy.usecases.global.exception.BusinessException;
import com.landy.usecases.global.exception.ErrorCode;

/** 짧은 선점 커밋 → 외부 조회 → 짧은 적용 커밋 순서를 사용자·배치에서 함께 쓴다. */
@Component
@RequiredArgsConstructor
@Slf4j
public class SubscriptionSyncDispatcher {

    private final SubscriptionSyncRecorder subscriptionSyncRecorder;
    private final RevenueCatClient revenueCatClient;
    private final RevenueCatProperties revenueCatProperties;
    private final Clock clock;

    public SyncOutcome synchronize(Long userId, String requestKey) {
        List<SubscriptionEnvironment> environments = enqueue(userId, requestKey);
        processRequested(userId, environments);
        return outcome(userId, environments);
    }

    /** 원천 확인 요청을 짧게 커밋한다. 이후 처리가 늦거나 중단돼도 배치가 같은 요청을 이어서 처리한다. */
    public List<SubscriptionEnvironment> enqueue(Long userId, String requestKey) {
        requireProvider();
        requireNoDatabaseTransaction();
        return subscriptionSyncRecorder.request(userId, requestKey);
    }

    /** 적재한 계정의 원천 확인을 수행한다. 실패는 기록한 뒤 {@code SUBSCRIPTION_SYNC_UNAVAILABLE}로 알린다. */
    public void processRequested(Long userId, List<SubscriptionEnvironment> environments) {
        for (SubscriptionEnvironment environment : environments) processPending(List.of(userId), environment);
    }

    /** 처리 뒤 남은 상태로 응답을 정한다. 실패 상태면 무료 확정이 아니라 확인 지연으로 알린다. */
    public SyncOutcome outcome(Long userId, List<SubscriptionEnvironment> environments) {
        if (subscriptionSyncRecorder.failed(userId, environments))
            throw BusinessException.of(ErrorCode.SUBSCRIPTION_SYNC_UNAVAILABLE);
        return new SyncOutcome(subscriptionSyncRecorder.pending(userId, environments));
    }

    /** 배치 조회가 선택한 사용자만 처리한다. RETRY 시한은 Recorder가 보존한다. */
    public void reconcile(Long userId) {
        if (!revenueCatProperties.enabled()) return;
        requireNoDatabaseTransaction();
        for (SubscriptionEnvironment environment : subscriptionSyncRecorder.requestReconciliation(userId))
            processPending(List.of(userId), environment);
    }

    public void processPending(Collection<Long> userIds, SubscriptionEnvironment environment) {
        if (!revenueCatProperties.enabled()) return;
        requireNoDatabaseTransaction();
        Set<Long> ownershipProcessed = new HashSet<>();
        for (Long userId : userIds.stream().distinct().sorted().toList()) {
            SubscriptionSyncRecorder.Work work = subscriptionSyncRecorder.claim(userId, environment);
            if (work.operationId() != null) {
                if (ownershipProcessed.add(work.operationId())) processOwnership(work.operationId());
                // 귀속 작업이 그룹 밖 저장 소유자 때문에 충돌로 끝나면 행이 바로 다시 열린다. 같은 호출에서 일반 재확인으로
                // 이어 가 저장 소유자를 포함한 새 귀속 작업을 만든다.
                work = subscriptionSyncRecorder.claim(userId, environment);
            }
            if (work.claim() != null) process(work.claim());
        }
    }

    private void process(SubscriptionSyncClaim claim) {
        SubscriptionSyncRecorder.ApplyResult result;
        try {
            List<SubscriptionSnapshot> snapshots =
                    revenueCatClient.fetch(claim.userUuid(), claim.environment(), deadline());
            result = subscriptionSyncRecorder.apply(claim, snapshots);
        } catch (RuntimeException exception) {
            String code = code(exception);
            subscriptionSyncRecorder.fail(
                    claim,
                    code,
                    exception instanceof SubscriptionVerificationException error ? error.retryAfter() : null);
            log.warn(
                    "구독 동기화 실패: errorCode={}, causeType={}",
                    code,
                    exception.getClass().getSimpleName());
            throw BusinessException.of(ErrorCode.SUBSCRIPTION_SYNC_UNAVAILABLE);
        }
        if (!result.conflictingUserIds().isEmpty()) {
            String key = "conflict:" + claim.userId() + ":" + claim.generation() + ":" + claim.token();
            Long operationId = subscriptionSyncRecorder.requestOwnership(
                    claim.environment(), result.conflictingUserIds(), key, null);
            processOwnership(operationId);
        }
    }

    private void processOwnership(Long operationId) {
        SubscriptionOwnershipClaim claim = subscriptionSyncRecorder.claimOwnership(operationId);
        if (claim == null) return;
        try {
            Instant deadline = deadline();
            Map<Long, List<SubscriptionSnapshot>> snapshots = new LinkedHashMap<>();
            for (Account account : claim.accounts()) {
                if (account.active() && claim.generations().containsKey(account.userId()))
                    snapshots.put(
                            account.userId(),
                            revenueCatClient.fetch(account.userUuid(), claim.environment(), deadline));
            }
            if (!subscriptionSyncRecorder.applyOwnership(claim, snapshots)) {
                // 오래된 token은 적용되지 않는다. 현재 실패 상태면 배치도 실패를 관측해야 한다.
                for (Account account : claim.accounts()) {
                    if (subscriptionSyncRecorder.failed(account.userId(), List.of(claim.environment())))
                        throw new SubscriptionVerificationException("OWNERSHIP_VERIFICATION_REQUIRED");
                }
            }
        } catch (RuntimeException exception) {
            String code = code(exception);
            subscriptionSyncRecorder.failOwnership(
                    claim,
                    code,
                    exception instanceof SubscriptionVerificationException error ? error.retryAfter() : null);
            log.warn(
                    "구독 귀속 동기화 실패: errorCode={}, causeType={}",
                    code,
                    exception.getClass().getSimpleName());
            throw BusinessException.of(ErrorCode.SUBSCRIPTION_SYNC_UNAVAILABLE);
        }
    }

    private Instant deadline() {
        return clock.instant().plus(revenueCatProperties.operationDeadline());
    }

    private String code(RuntimeException exception) {
        return exception instanceof SubscriptionVerificationException error ? error.code() : "SYNC_INTERNAL_FAILURE";
    }

    private void requireProvider() {
        if (!revenueCatProperties.enabled()) throw BusinessException.of(ErrorCode.SUBSCRIPTION_PROVIDER_DISABLED);
    }

    private void requireNoDatabaseTransaction() {
        // Batch의 resourceless chunk도 논리 active flag를 켠다. 실제 JDBC/JPA 자원이 없는 그 문맥은
        // 허용하되, provider HTTP 동안 물리 DB 트랜잭션이 유지되는 호출은 거부한다.
        boolean databaseResources = TransactionSynchronizationManager.getResourceMap().keySet().stream()
                .anyMatch(key -> key instanceof EntityManagerFactory || key instanceof DataSource);
        if (TransactionSynchronizationManager.isActualTransactionActive() && databaseResources) {
            throw new IllegalStateException("Subscription HTTP dispatch requires no database transaction");
        }
    }

    public record SyncOutcome(boolean pending) {}
}
