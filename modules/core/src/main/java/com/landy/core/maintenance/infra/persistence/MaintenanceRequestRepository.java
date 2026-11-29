package com.landy.core.maintenance.infra.persistence;

import java.util.Optional;

import jakarta.persistence.LockModeType;

import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Slice;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;

import com.landy.core.maintenance.domain.entity.MaintenanceRequest;

public interface MaintenanceRequestRepository extends JpaRepository<MaintenanceRequest, Long> {

    Optional<MaintenanceRequest> findByRequestIdAndDeletedAtIsNull(Long requestId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select r from MaintenanceRequest r where r.requestId = :requestId and r.deletedAt is null")
    Optional<MaintenanceRequest> findActiveByRequestIdForUpdate(Long requestId);

    Slice<MaintenanceRequest> findByUserIdAndDeletedAtIsNullOrderByCreatedAtDescRequestIdDesc(
            Long userId, Pageable pageable);
}
