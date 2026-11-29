package com.landy.core.subscription.infra.persistence;

import java.util.List;
import java.util.Optional;

import jakarta.persistence.LockModeType;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import com.landy.core.subscription.domain.entity.StoreSubscription;
import com.landy.core.subscription.domain.type.SubscriptionEnvironment;

public interface StoreSubscriptionRepository extends JpaRepository<StoreSubscription, Long> {

    List<StoreSubscription> findAllByUserIdAndDeletedAtIsNull(Long userId);

    List<StoreSubscription> findAllByUserIdAndEnvironment(Long userId, SubscriptionEnvironment environment);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query(
            "select s from StoreSubscription s where s.environment = :environment and s.revenuecatSubscriptionId = :subscriptionId")
    Optional<StoreSubscription> findForUpdate(
            @Param("environment") SubscriptionEnvironment environment, @Param("subscriptionId") String subscriptionId);
}
