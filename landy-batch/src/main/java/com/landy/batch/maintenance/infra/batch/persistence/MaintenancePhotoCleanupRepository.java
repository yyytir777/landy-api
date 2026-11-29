package com.landy.batch.maintenance.infra.batch.persistence;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

/** 저장소 정리 배치의 후보·대상 조회다. 부모 요청 잠금은 사용자 경로와 같은 core 사진 저장소의 잠금을 쓴다. */
public interface MaintenancePhotoCleanupRepository extends Repository<MaintenancePhotoCleanupTarget, Long> {

    Optional<MaintenancePhotoCleanupTarget> findById(Long photoId);

    /** 사진을 적재하지 않고 부모 요청 ID만 읽어 부모 행을 먼저 잠글 수 있게 한다. */
    @Query("select p.requestId from MaintenancePhotoCleanupTarget p where p.photoId=:photoId")
    Optional<Long> findRequestIdForPhotoId(@Param("photoId") Long photoId);

    @Query(
            "select p.photoId from MaintenancePhotoCleanupTarget p where p.status in (com.landy.core.maintenance.domain.type.MaintenancePhotoStatus.PURGE_PENDING, com.landy.core.maintenance.domain.type.MaintenancePhotoStatus.UPLOADING) and p.createdAt<=:stale and (p.uploadExpiresAt is null or p.uploadExpiresAt<=:stale) and p.photoId > :afterId order by p.photoId")
    List<Long> findCleanupCandidates(
            @Param("stale") LocalDateTime stale, @Param("afterId") long afterId, Pageable pageable);
}
