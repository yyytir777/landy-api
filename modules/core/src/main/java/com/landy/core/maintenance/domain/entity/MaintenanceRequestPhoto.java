package com.landy.core.maintenance.domain.entity;

import java.time.LocalDateTime;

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
 * 임대인 초안의 첨부 사진 행이다. 업로드·삭제 의도는 사용자 경로가 쓰고, 저장소 정리 시도와 완료는 배치 매핑이 기록한다.
 * 두 매핑 모두 부모 요청 행을 잠근 뒤 바꾸며 변경한 컬럼만 UPDATE한다.
 */
@Entity
@Table(name = "maintenance_request_photos")
@DynamicUpdate
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class MaintenanceRequestPhoto extends BaseEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "photo_id")
    private Long photoId;

    @Column(name = "request_id", nullable = false)
    private Long requestId;

    @Column(name = "user_id", nullable = false)
    private Long userId;

    @Column(name = "storage_key", nullable = false, length = 512)
    private String storageKey;

    @Column(name = "object_version_id", length = 1024)
    private String objectVersionId;

    @Column(name = "content_type", nullable = false, length = 32)
    private String contentType;

    @Column(name = "size_bytes", nullable = false)
    private long sizeBytes;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 32)
    private MaintenancePhotoStatus status;

    @Column(name = "upload_expires_at")
    private LocalDateTime uploadExpiresAt;

    @Column(name = "upload_settled_at")
    private LocalDateTime uploadSettledAt;

    public static MaintenanceRequestPhoto start(Long requestId, Long userId, String key, String type, long size) {
        MaintenanceRequestPhoto photo = new MaintenanceRequestPhoto();
        photo.requestId = requestId;
        photo.userId = userId;
        photo.storageKey = key;
        photo.contentType = type;
        photo.sizeBytes = size;
        photo.status = MaintenancePhotoStatus.UPLOADING;
        return photo;
    }

    public void uploadIssued(LocalDateTime expiresAt) {
        if (status != MaintenancePhotoStatus.UPLOADING || isDeleted() || uploadExpiresAt != null)
            throw new IllegalStateException("Photo upload capability cannot be issued");
        uploadExpiresAt = java.util.Objects.requireNonNull(expiresAt, "expiresAt");
    }

    public void ready(String version, LocalDateTime now) {
        if (status != MaintenancePhotoStatus.UPLOADING || isDeleted())
            throw new IllegalStateException("Photo cannot become ready");
        objectVersionId = version;
        uploadSettledAt = now;
        status = MaintenancePhotoStatus.READY;
    }

    public void requestPurge(LocalDateTime now) {
        if (status == MaintenancePhotoStatus.PURGED) return;
        if (!isDeleted()) markDeleted(now);
        status = MaintenancePhotoStatus.PURGE_PENDING;
    }

    public void uploadRejected(LocalDateTime now) {
        uploadSettledAt = now;
        if (!isDeleted()) markDeleted(now);
        status = MaintenancePhotoStatus.PURGE_PENDING;
    }
}
