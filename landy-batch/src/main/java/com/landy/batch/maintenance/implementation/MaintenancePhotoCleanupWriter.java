package com.landy.batch.maintenance.implementation;

import java.time.LocalDateTime;

import jakarta.persistence.EntityManager;

import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import lombok.RequiredArgsConstructor;

import com.landy.batch.maintenance.infra.batch.persistence.MaintenancePhotoCleanupRepository;
import com.landy.batch.maintenance.infra.batch.persistence.MaintenancePhotoCleanupTarget;
import com.landy.core.maintenance.domain.type.MaintenancePhotoStatus;
import com.landy.core.maintenance.infra.persistence.MaintenancePhotoRepository;

/**
 * 정리 시도와 완료를 각각 독립 트랜잭션으로 기록한다. 사용자 업로드 완료·삭제·탈퇴 정리와 같은 부모 요청 행을 먼저 잠가
 * 직렬화하고, 저장소 삭제는 두 커밋 사이 트랜잭션 밖에서 수행한다.
 */
@Component
@RequiredArgsConstructor
@Transactional
public class MaintenancePhotoCleanupWriter {

    private final MaintenancePhotoRepository maintenancePhotoRepository;
    private final MaintenancePhotoCleanupRepository maintenancePhotoCleanupRepository;
    private final EntityManager entityManager;

    /**
     * 사진의 부모를 잠근 뒤 정리 가능 상태를 다시 확인하고 삭제 시도를 기록한다. 삭제가 불필요하거나 아직 이르면 null을 반환한다.
     */
    public MaintenancePhotoCleanupTarget prepare(Long photoId, LocalDateTime now) {
        Long requestId = maintenancePhotoCleanupRepository
                .findRequestIdForPhotoId(photoId)
                .orElse(null);
        if (requestId == null) return null;
        maintenancePhotoRepository.lockParent(requestId);
        MaintenancePhotoCleanupTarget photo =
                maintenancePhotoCleanupRepository.findById(photoId).orElseThrow();
        if (photo.getStatus() == MaintenancePhotoStatus.PURGED
                || photo.getStatus() == MaintenancePhotoStatus.READY
                || !photo.cleanupEligible(now)) return null;
        // 삭제 대기 전이는 사용자 경로와 같은 core 전이로 남기고, 반영된 상태를 다시 읽어 정리 시도만 배치 매핑에 기록한다.
        maintenancePhotoRepository.findById(photoId).orElseThrow().requestPurge(now);
        maintenancePhotoRepository.flush();
        entityManager.refresh(photo);
        photo.recordCleanupAttempt(now);
        return photo;
    }

    /**
     * 저장소 삭제가 끝난 사진을 부모 잠금 아래 완료 상태로 바꿔 다시 정리하지 않게 한다.
     */
    public void finish(MaintenancePhotoCleanupTarget photo) {
        maintenancePhotoRepository.lockParent(photo.getRequestId());
        MaintenancePhotoCleanupTarget storedPhoto =
                maintenancePhotoCleanupRepository.findById(photo.getPhotoId()).orElseThrow();
        if (storedPhoto.getStatus() == MaintenancePhotoStatus.PURGE_PENDING) storedPhoto.purged();
    }
}
