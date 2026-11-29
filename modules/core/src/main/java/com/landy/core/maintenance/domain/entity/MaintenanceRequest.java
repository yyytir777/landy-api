package com.landy.core.maintenance.domain.entity;

import java.time.LocalDateTime;
import java.util.List;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import org.hibernate.annotations.DynamicUpdate;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

import com.landy.core.global.entity.BaseEntity;
import com.landy.core.maintenance.domain.type.MaintenanceCategory;
import com.landy.core.maintenance.domain.type.MaintenanceCloseReason;
import com.landy.core.maintenance.domain.type.MaintenanceProcessingStatus;
import com.landy.core.maintenance.domain.type.MaintenanceRequestStatus;
import com.landy.core.maintenance.domain.type.MaintenanceTiming;
import com.landy.core.maintenance.domain.vo.MaintenanceDraftData;
import com.landy.core.maintenance.domain.vo.MaintenanceValidation;
import com.landy.usecases.global.exception.BusinessException;
import com.landy.usecases.global.exception.ErrorCode;

/**
 * 임대인이 작성·제출·마감하는 견적 요청 행이다.
 *
 * <p>모집 시작 시각과 공통 마감 기한은 운영자 전달·처리 기록만 정하므로 읽기 전용으로 매핑한다. 같은 행의 관리자 매핑과 함께
 * 쓰는 상태·종료·처리 컬럼은 행 잠금 뒤에만 바꾸고, 변경한 컬럼만 UPDATE해 다른 매핑의 값을 덮어쓰지 않는다.
 */
@Entity
@Table(name = "maintenance_requests")
@DynamicUpdate
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class MaintenanceRequest extends BaseEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "request_id")
    private Long requestId;

    @Column(name = "user_id", nullable = false)
    private Long userId;

    @Column(name = "property_id")
    private Long propertyId;

    @Column(name = "address_snapshot", length = 500)
    private String addressSnapshot;

    @Column(name = "latitude")
    private Double latitude;

    @Column(name = "longitude")
    private Double longitude;

    @Column(name = "location_detail", length = 500)
    private String locationDetail;

    @Enumerated(EnumType.STRING)
    @Column(name = "category", length = 32)
    private MaintenanceCategory category;

    @Column(name = "description", length = 5000)
    private String description;

    @Enumerated(EnumType.STRING)
    @Column(name = "preferred_timing", length = 32)
    private MaintenanceTiming preferredTiming;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "draft_vendor_ids", nullable = false, columnDefinition = "jsonb")
    private List<Long> draftVendorIds;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 32)
    private MaintenanceRequestStatus status;

    @Enumerated(EnumType.STRING)
    @Column(name = "processing_status", length = 32)
    private MaintenanceProcessingStatus processingStatus;

    @Column(name = "processing_reason", length = 1000)
    private String processingReason;

    @Column(name = "processing_updated_at")
    private LocalDateTime processingUpdatedAt;

    @Column(name = "submitted_at")
    private LocalDateTime submittedAt;

    @Column(name = "collection_started_at", insertable = false, updatable = false)
    private LocalDateTime collectionStartedAt;

    @Column(name = "closes_at", insertable = false, updatable = false)
    private LocalDateTime closesAt;

    @Column(name = "closed_at")
    private LocalDateTime closedAt;

    @Enumerated(EnumType.STRING)
    @Column(name = "close_reason", length = 32)
    private MaintenanceCloseReason closeReason;

    public static MaintenanceRequest createDraft(Long userId, MaintenanceDraftData data) {
        MaintenanceValidation.require(userId != null && userId > 0);
        MaintenanceRequest request = new MaintenanceRequest();
        request.userId = userId;
        request.status = MaintenanceRequestStatus.DRAFT;
        request.replaceDraft(data);
        return request;
    }

    public void replaceDraft(MaintenanceDraftData data) {
        requireState(status == MaintenanceRequestStatus.DRAFT && !isDeleted());
        MaintenanceValidation.require(data != null);
        propertyId = data.propertyId();
        addressSnapshot = data.addressSnapshot();
        latitude = data.latitude();
        longitude = data.longitude();
        locationDetail = data.locationDetail();
        category = data.category();
        description = data.description();
        preferredTiming = data.preferredTiming();
        draftVendorIds = data.draftVendorIds();
    }
    /** 호출 서비스는 전이 전 선택 ID로 견적 행을 만든다. 같은 요청 잠금 안에서 함께 커밋한다. */
    public void submit(LocalDateTime now) {
        now = MaintenanceValidation.normalizeTime(now);
        requireState(!isDeleted());
        if (status != MaintenanceRequestStatus.DRAFT) return;
        MaintenanceDraftData submissionData = draftData();
        submissionData.validateForSubmission();
        MaintenanceValidation.require(now != null);
        status = MaintenanceRequestStatus.SUBMITTED;
        processingStatus = MaintenanceProcessingStatus.WAITING;
        submittedAt = now;
        draftVendorIds = List.of();
    }

    public boolean isRejected() {
        return closeReason == MaintenanceCloseReason.REJECTED;
    }

    public void close(MaintenanceCloseReason reason, LocalDateTime now) {
        now = MaintenanceValidation.normalizeTime(now);
        requireState(!isDeleted() && status != MaintenanceRequestStatus.DRAFT);
        if (status == MaintenanceRequestStatus.CLOSED) return;
        MaintenanceValidation.require(reason != null
                && reason != MaintenanceCloseReason.REJECTED
                && now != null
                && !now.isBefore(submittedAt));
        if (reason == MaintenanceCloseReason.DEADLINE) requireState(isDeadlineReached(now));
        // 이미 예정 기한을 지났으면 수동 요청도 예정 시각에 자동 종료된 의미를 유지한다.
        closeReason = isDeadlineReached(now) ? MaintenanceCloseReason.DEADLINE : reason;
        closedAt = closeReason == MaintenanceCloseReason.DEADLINE ? closesAt : now;
        status = MaintenanceRequestStatus.CLOSED;
        clearProcessing();
    }

    public boolean isDeadlineReached(LocalDateTime now) {
        return closesAt != null && !MaintenanceValidation.normalizeTime(now).isBefore(closesAt);
    }

    public MaintenanceDraftData draftData() {
        return new MaintenanceDraftData(
                propertyId,
                addressSnapshot,
                latitude,
                longitude,
                locationDetail,
                category,
                description,
                preferredTiming,
                draftVendorIds);
    }

    public List<Long> getDraftVendorIds() {
        return List.copyOf(draftVendorIds);
    }

    public void deleteDraft(LocalDateTime now) {
        requireState(status == MaintenanceRequestStatus.DRAFT);
        markDeleted(MaintenanceValidation.normalizeTime(now));
    }

    private void requireState(boolean valid) {
        if (!valid) throw BusinessException.of(ErrorCode.MAINTENANCE_STATE_CONFLICT);
    }

    /** 관리자 매핑의 처리 입력 기한·기록자는 처리 상태가 있을 때만 의미가 있으므로 공개 처리 정보만 지운다. */
    private void clearProcessing() {
        processingStatus = null;
        processingReason = null;
        processingUpdatedAt = null;
    }
}
