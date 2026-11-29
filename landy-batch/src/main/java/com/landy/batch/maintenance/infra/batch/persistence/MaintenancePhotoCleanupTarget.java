package com.landy.batch.maintenance.infra.batch.persistence;

import java.time.LocalDateTime;
import java.util.Objects;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import org.hibernate.annotations.DynamicUpdate;

import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

import com.landy.core.global.entity.BaseEntity;
import com.landy.core.maintenance.domain.type.MaintenancePhotoStatus;

/**
 * 저장소 정리 배치가 보는 maintenance_request_photos 행이다. 업로드·첨부·삭제 의도(삭제 대기 전이 포함)는 core
 * {@code MaintenanceRequestPhoto}가 소유하고, 이 매핑은 배치만 쓰는 정리 대상 판정과 정리 시도·완료 기록만 한다.
 *
 * <p>배치는 사진 행을 만들지 않으므로 업무 컬럼을 insert에서 제외하고 persist하지 않는다. core와 함께 쓰는 status는 부모 요청 행을
 * 잠근 뒤에만 바꾸고 변경한 컬럼만 UPDATE한다. 공통 컬럼 정의는 core 매핑과 같게 둔다.
 */
@Entity(name = "MaintenancePhotoCleanupTarget")
@Table(name = "maintenance_request_photos")
@DynamicUpdate
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class MaintenancePhotoCleanupTarget extends BaseEntity {

    // 배치는 행을 만들지 않는다. 생성 전략은 스키마 생성 시 core 매핑과 같은 IDENTITY 키를 유지하려고 맞춘다.
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "photo_id")
    private Long photoId;

    @Column(name = "request_id", nullable = false, insertable = false, updatable = false)
    private Long requestId;

    @Column(name = "storage_key", nullable = false, length = 512, insertable = false, updatable = false)
    private String storageKey;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 32, insertable = false)
    private MaintenancePhotoStatus status;

    @Column(name = "upload_expires_at", insertable = false, updatable = false)
    private LocalDateTime uploadExpiresAt;

    @Column(name = "last_cleanup_attempt_at", insertable = false)
    private LocalDateTime lastCleanupAttemptAt;

    /** 삭제 후에도 아직 유효한 조건부 업로드 URL로 다시 업로드할 수 없도록 충분히 기다린다. */
    public boolean cleanupEligible(LocalDateTime now) {
        LocalDateTime cutoff = now.minusHours(24);
        return !getCreatedAt().isAfter(cutoff) && (uploadExpiresAt == null || !uploadExpiresAt.isAfter(cutoff));
    }

    /** 외부 I/O 전에 실행 기준 시각을 저장해 마지막 정리 시도를 추적한다. 같은 실행의 순회는 사진 ID 커서로 이어간다. */
    public void recordCleanupAttempt(LocalDateTime now) {
        if (status != MaintenancePhotoStatus.PURGE_PENDING)
            throw new IllegalStateException("Photo is not pending purge");
        lastCleanupAttemptAt = Objects.requireNonNull(now, "now");
    }

    public void purged() {
        if (status != MaintenancePhotoStatus.PURGE_PENDING)
            throw new IllegalStateException("Photo is not pending purge");
        status = MaintenancePhotoStatus.PURGED;
    }
}
