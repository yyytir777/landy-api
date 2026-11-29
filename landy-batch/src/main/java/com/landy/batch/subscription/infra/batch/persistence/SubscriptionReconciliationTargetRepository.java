package com.landy.batch.subscription.infra.batch.persistence;

import java.time.Instant;
import java.util.List;

import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;

/** 대상 전체를 offset 순회하지 않고 각 우선순위에서 가장 오래 확인하지 않은 사용자부터 작은 묶음을 읽는다. */
public interface SubscriptionReconciliationTargetRepository extends Repository<SubscriptionSyncTarget, Long> {

    String ACTIVE_AND_CLAIMABLE = """
            select target.userId from SubscriptionSyncTarget target
            where target.deletedAt is null
              and target.userId not in :excludedUserIds
              and exists (select account.userId from User account
                  where account.userId = target.userId and account.deletedAt is null)
              and target.state <> com.landy.core.subscription.domain.type.SubscriptionSyncState.STOPPED
              and (
                target.state = com.landy.core.subscription.domain.type.SubscriptionSyncState.SUCCEEDED
                or (target.state = com.landy.core.subscription.domain.type.SubscriptionSyncState.PROCESSING
                    and target.leaseUntil <= :now)
                or (target.state <> com.landy.core.subscription.domain.type.SubscriptionSyncState.PROCESSING
                    and target.nextAttemptAt <= :now)
              )
            """;
    String OLDEST_FIRST = """
            order by target.lastSuccessAt asc nulls first, target.subscriptionSyncRequestId asc
            """;

    @Query(ACTIVE_AND_CLAIMABLE + """
              and exists (select subscription.storeSubscriptionId from StoreSubscriptionTarget subscription
                where subscription.userId = target.userId and subscription.environment = target.environment
                  and subscription.deletedAt is null and subscription.givesAccess = true
                  and subscription.verifiedAccessUntil <= :graceReadyAt
                  and subscription.verifiedAccessUntil > :recentExpirySince)
            """ + OLDEST_FIRST)
    List<Long> findGraceReady(
            Instant now, Instant graceReadyAt, Instant recentExpirySince, List<Long> excludedUserIds, Pageable page);

    @Query(ACTIVE_AND_CLAIMABLE + """
              and target.state <> com.landy.core.subscription.domain.type.SubscriptionSyncState.SUCCEEDED
            """ + OLDEST_FIRST)
    List<Long> findReady(Instant now, List<Long> excludedUserIds, Pageable page);

    @Query(ACTIVE_AND_CLAIMABLE + """
              and target.state = com.landy.core.subscription.domain.type.SubscriptionSyncState.SUCCEEDED
              and (target.lastSuccessAt is null or target.lastSuccessAt <= :freshnessCutoff)
              and exists (select subscription.storeSubscriptionId from StoreSubscriptionTarget subscription
                where subscription.userId = target.userId and subscription.environment = target.environment
                  and subscription.deletedAt is null
                  and (subscription.givesAccess = true or subscription.accessEnd >= :recentExpirySince))
            """ + OLDEST_FIRST)
    List<Long> findRecent(
            Instant now, Instant freshnessCutoff, Instant recentExpirySince, List<Long> excludedUserIds, Pageable page);

    @Query(ACTIVE_AND_CLAIMABLE + """
              and target.state = com.landy.core.subscription.domain.type.SubscriptionSyncState.SUCCEEDED
              and (target.lastSuccessAt is null or target.lastSuccessAt <= :sweepCutoff)
            """ + OLDEST_FIRST)
    List<Long> findSweep(Instant now, Instant sweepCutoff, List<Long> excludedUserIds, Pageable page);
}
