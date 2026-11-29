package com.landy.admin.infra.persistence;

import java.util.List;
import java.util.Optional;

import jakarta.persistence.LockModeType;

import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

import com.landy.admin.domain.entity.AdminSubscriptionSyncRequest;
import com.landy.admin.domain.type.AdminSubscriptionEnvironment;

public interface AdminSubscriptionSyncRequestRepository extends Repository<AdminSubscriptionSyncRequest, Long> {

    List<AdminSubscriptionSyncRequest> findAllByUserIdOrderByEnvironmentAsc(Long userId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select r from AdminSubscriptionSyncRequest r where r.userId = :userId and r.environment = :environment")
    Optional<AdminSubscriptionSyncRequest> lockByUserAndEnvironment(
            @Param("userId") Long userId, @Param("environment") AdminSubscriptionEnvironment environment);

    AdminSubscriptionSyncRequest save(AdminSubscriptionSyncRequest request);
}
