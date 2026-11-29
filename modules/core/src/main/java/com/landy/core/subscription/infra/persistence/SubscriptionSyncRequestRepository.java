package com.landy.core.subscription.infra.persistence;

import java.util.List;
import java.util.Optional;

import jakarta.persistence.LockModeType;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import com.landy.core.subscription.domain.entity.SubscriptionSyncRequest;
import com.landy.core.subscription.domain.type.SubscriptionEnvironment;

public interface SubscriptionSyncRequestRepository extends JpaRepository<SubscriptionSyncRequest, Long> {

    List<SubscriptionSyncRequest> findAllByUserId(Long userId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select s from SubscriptionSyncRequest s where s.userId = :userId and s.environment = :environment")
    Optional<SubscriptionSyncRequest> findForUpdate(
            @Param("userId") Long userId, @Param("environment") SubscriptionEnvironment environment);
}
