package com.landy.core.maintenance.infra.persistence;

import java.util.List;
import java.util.Optional;

import jakarta.persistence.LockModeType;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import com.landy.core.maintenance.domain.entity.MaintenanceRequest;
import com.landy.core.maintenance.domain.entity.MaintenanceRequestPhoto;

public interface MaintenancePhotoRepository extends JpaRepository<MaintenanceRequestPhoto, Long> {

    @Query("select r from MaintenanceRequest r where r.requestId=:requestId")
    Optional<MaintenanceRequest> findParent(@Param("requestId") Long requestId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select r from MaintenanceRequest r where r.requestId=:requestId")
    Optional<MaintenanceRequest> lockParent(@Param("requestId") Long requestId);

    List<MaintenanceRequestPhoto> findByRequestIdOrderByPhotoIdAsc(Long requestId);
}
