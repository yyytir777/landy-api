package com.landy.core.subscription.infra.persistence;

import java.util.List;
import java.util.Optional;

import jakarta.persistence.LockModeType;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import com.landy.core.subscription.domain.entity.SubscriptionOwnershipOperation;
import com.landy.core.subscription.domain.type.SubscriptionEnvironment;

public interface SubscriptionOwnershipOperationRepository extends JpaRepository<SubscriptionOwnershipOperation, Long> {

    Optional<SubscriptionOwnershipOperation> findByEnvironmentAndDedupKey(
            SubscriptionEnvironment environment, String dedupKey);

    /**
     * 구성원의 동기화를 대신하거나 기다리게 하는 작업이다. {@code CONFLICT}는 같은 구성원으로 다시 실행해도 결과가 같은
     * 격리 기록이라 제외한다. 남겨 두면 그룹 밖 소유자를 포함하지 못한 작업이 구성원의 일반 재확인과 새 구매 반영을 영구히
     * 막는다. 충돌은 다음 일반 재확인이 현재 소유자를 포함한 새 작업으로 다시 판정한다.
     */
    @Query("""
            select o from SubscriptionOwnershipOperation o where o.environment = :environment
            and o.state in ('PENDING', 'PROCESSING', 'RETRY', 'DEAD')
            and (o.memberUserIds = :member or o.memberUserIds like :first or o.memberUserIds like :middle or o.memberUserIds like :last)
            order by o.subscriptionOwnershipOperationId
            """)
    List<SubscriptionOwnershipOperation> findOpenForMember(
            @Param("environment") SubscriptionEnvironment environment,
            @Param("member") String member,
            @Param("first") String first,
            @Param("middle") String middle,
            @Param("last") String last);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select o from SubscriptionOwnershipOperation o where o.subscriptionOwnershipOperationId = :id")
    Optional<SubscriptionOwnershipOperation> findForUpdate(@Param("id") Long id);
}
