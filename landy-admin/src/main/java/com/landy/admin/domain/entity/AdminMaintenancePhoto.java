package com.landy.admin.domain.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import org.hibernate.annotations.Immutable;

import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

import com.landy.admin.domain.type.AdminMaintenancePhotoStatus;
import com.landy.admin.global.entity.AdminBaseEntity;

/**
 * 관리자 상세와 사진 열람이 읽는 maintenance_request_photos 행이다. 업로드·삭제 의도는 사용자 경로가, 저장소 정리는 배치가 기록하며
 * 관리자는 읽기만 한다.
 *
 * <p>같은 테이블의 다른 매핑과 테스트 H2 스키마를 함께 만들고 운영은 스키마를 검증만 하므로 컬럼 정의는 사용자 경로 매핑과 글자까지
 * 같게 둔다. 저장소 키는 사용자 경로가 만든 값을 그대로 서명에 쓴다.
 */
@Entity(name = "AdminMaintenancePhoto")
@Table(name = "maintenance_request_photos")
@Immutable
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class AdminMaintenancePhoto extends AdminBaseEntity {

    // 관리자는 행을 만들지 않는다. 생성 전략은 스키마 생성 시 사용자 경로 매핑과 같은 IDENTITY 키를 유지하려고 맞춘다.
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "photo_id")
    private Long photoId;

    @Column(name = "request_id", nullable = false, insertable = false, updatable = false)
    private Long requestId;

    @Column(name = "storage_key", nullable = false, length = 512, insertable = false, updatable = false)
    private String storageKey;

    // 첨부 완료 때 확정한 객체 버전이다. 버전 관리가 꺼진 저장소에서는 비어 있으며 그때는 버전 없이 서명한다.
    @Column(name = "object_version_id", length = 1024, insertable = false, updatable = false)
    private String objectVersionId;

    @Column(name = "content_type", nullable = false, length = 32, insertable = false, updatable = false)
    private String contentType;

    @Column(name = "size_bytes", nullable = false, insertable = false, updatable = false)
    private long sizeBytes;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 32, insertable = false, updatable = false)
    private AdminMaintenancePhotoStatus status;
}
