package com.landy.admin.domain.entity;

import java.time.LocalDateTime;
import java.util.List;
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
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

import com.landy.admin.domain.type.AdminMaintenanceCategory;
import com.landy.admin.domain.type.AdminMaintenanceCloseReason;
import com.landy.admin.domain.type.AdminMaintenanceProcessingStatus;
import com.landy.admin.domain.type.AdminMaintenanceRequestStatus;
import com.landy.admin.domain.type.AdminMaintenanceTiming;
import com.landy.admin.domain.vo.AdminMaintenanceValidation;
import com.landy.admin.domain.vo.MaintenanceProcessingUpdate;
import com.landy.admin.global.entity.AdminBaseEntity;
import com.landy.admin.global.exception.AdminErrorCode;
import com.landy.admin.global.exception.AdminException;

/**
 * 관리자가 읽고 바꾸는 maintenance_requests 행이다. 초안 작성·제출·사용자 마감은 사용자 경로가 소유하고, 이 매핑은 운영 목록·상세의
 * 조회와 첫 전달의 모집 시작, 공통 기한 연장, 처리 상태와 반려, 기록 전 기한 마감만 다룬다.
 *
 * <p>관리자는 요청 행을 만들지 않으므로 업무 컬럼을 insert에서 제외하고 persist하지 않는다. 요청 내용·소유자·제출 시각은 읽기만 하고,
 * 사용자 경로와 함께 쓰는 상태·종료·처리 컬럼은 같은 행 잠금 뒤에 바꾸며 변경한 컬럼만 UPDATE한다. 같은 테이블의 다른 매핑과 테스트
 * H2 스키마를 함께 만들고 운영은 스키마를 검증만 하므로 컬럼 정의는 사용자 경로 매핑과 글자까지 같게 둔다.
 */
@Entity(name = "AdminMaintenanceRequestOperation")
@Table(name = "maintenance_requests")
@DynamicUpdate
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class AdminMaintenanceRequestOperation extends AdminBaseEntity {

    // 관리자는 행을 만들지 않는다. 생성 전략은 스키마 생성 시 사용자 경로 매핑과 같은 IDENTITY 키를 유지하려고 맞춘다.
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "request_id")
    private Long requestId;

    @Column(name = "user_id", nullable = false, insertable = false, updatable = false)
    private Long userId;

    // 요청 내용은 임대인이 초안에서 작성하고 제출 뒤에는 바뀌지 않는다. 관리자 상세·목록과 업체 전달 문구가 읽기만 한다.
    @Column(name = "property_id", insertable = false, updatable = false)
    private Long propertyId;

    @Column(name = "address_snapshot", length = 500, insertable = false, updatable = false)
    private String addressSnapshot;

    @Column(name = "latitude", insertable = false, updatable = false)
    private Double latitude;

    @Column(name = "longitude", insertable = false, updatable = false)
    private Double longitude;

    @Column(name = "location_detail", length = 500, insertable = false, updatable = false)
    private String locationDetail;

    @Enumerated(EnumType.STRING)
    @Column(name = "category", length = 32, insertable = false, updatable = false)
    private AdminMaintenanceCategory category;

    @Column(name = "description", length = 5000, insertable = false, updatable = false)
    private String description;

    @Enumerated(EnumType.STRING)
    @Column(name = "preferred_timing", length = 32, insertable = false, updatable = false)
    private AdminMaintenanceTiming preferredTiming;

    // 초안에서 고른 업체 ID다. 제출하면 견적 행으로 옮기고 빈 목록으로 비우므로 운영 대상 요청에서는 보통 비어 있다.
    @JdbcTypeCode(SqlTypes.JSON)
    @Column(
            name = "draft_vendor_ids",
            nullable = false,
            columnDefinition = "jsonb",
            insertable = false,
            updatable = false)
    private List<Long> draftVendorIds;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 32, insertable = false)
    private AdminMaintenanceRequestStatus status;

    @Enumerated(EnumType.STRING)
    @Column(name = "processing_status", length = 32, insertable = false)
    private AdminMaintenanceProcessingStatus processingStatus;

    @Column(name = "processing_reason", length = 1000, insertable = false)
    private String processingReason;

    // 마지막 처리 입력의 기한. 최초 전달이나 다른 업체가 늘린 공통 closesAt과 구분한다.
    // 처리 상태가 있을 때만 의미가 있으며 사용자 마감·정기 만료는 이 값을 지우지 않는다.
    @Column(name = "processing_closes_at", insertable = false)
    private LocalDateTime processingClosesAt;

    @Column(name = "processing_updated_at", insertable = false)
    private LocalDateTime processingUpdatedAt;

    @Column(name = "processing_updated_by_user_id", insertable = false)
    private Long processingUpdatedByUserId;

    @Column(name = "submitted_at", insertable = false, updatable = false)
    private LocalDateTime submittedAt;

    @Column(name = "collection_started_at", insertable = false)
    private LocalDateTime collectionStartedAt;

    @Column(name = "closes_at", insertable = false)
    private LocalDateTime closesAt;

    @Column(name = "closed_at", insertable = false)
    private LocalDateTime closedAt;

    @Enumerated(EnumType.STRING)
    @Column(name = "close_reason", length = 32, insertable = false)
    private AdminMaintenanceCloseReason closeReason;

    /** 첫 실제 전달부터 48시간의 모집 기한을 시작하며, 운영자가 더 늦게 정한 기한은 유지한다. */
    public void startCollection(LocalDateTime sentAt, LocalDateTime now) {
        sentAt = AdminMaintenanceValidation.normalizeTime(sentAt);
        now = AdminMaintenanceValidation.normalizeTime(now);
        requireState(!isDeleted()
                && (status == AdminMaintenanceRequestStatus.SUBMITTED
                        || status == AdminMaintenanceRequestStatus.COLLECTING)
                && !isDeadlineReached(now));
        AdminMaintenanceValidation.require(sentAt != null && !sentAt.isBefore(submittedAt) && !sentAt.isAfter(now));
        if (collectionStartedAt != null) {
            AdminMaintenanceValidation.require(!sentAt.isBefore(collectionStartedAt));
            return;
        }
        LocalDateTime normalDeadline = sentAt.plusHours(48);
        AdminMaintenanceValidation.require(closesAt != null || normalDeadline.isAfter(now));
        collectionStartedAt = sentAt;
        if (closesAt == null || closesAt.isBefore(normalDeadline)) closesAt = normalDeadline;
        status = AdminMaintenanceRequestStatus.COLLECTING;
    }

    /** 모집과 운영 상태는 분리하되, 반려는 요청을 종료하고 최초 사유와 기록자를 보존한다. */
    public void changeProcessing(MaintenanceProcessingUpdate data, Long actor, LocalDateTime now) {
        now = AdminMaintenanceValidation.normalizeTime(now);
        requireState(!isDeleted() && status != AdminMaintenanceRequestStatus.DRAFT);
        AdminMaintenanceValidation.require(
                data != null && actor != null && actor > 0 && now != null && !now.isBefore(submittedAt));
        if (isRejected()) {
            requireState(data.status() == AdminMaintenanceProcessingStatus.REJECTED
                    && Objects.equals(processingReason, data.reason()));
            return;
        }
        requireState(status != AdminMaintenanceRequestStatus.CLOSED && !isDeadlineReached(now));
        boolean unchanged = processingStatus == data.status()
                && Objects.equals(processingReason, data.reason())
                && Objects.equals(processingClosesAt, data.closesAt());
        if (unchanged) return;
        if (data.status() == AdminMaintenanceProcessingStatus.DELAYED) extendDeadline(data.closesAt(), now);
        processingStatus = data.status();
        processingReason = data.reason();
        processingClosesAt = data.closesAt();
        processingUpdatedAt = now;
        processingUpdatedByUserId = actor;
        if (data.status() == AdminMaintenanceProcessingStatus.REJECTED) {
            status = AdminMaintenanceRequestStatus.CLOSED;
            closeReason = AdminMaintenanceCloseReason.REJECTED;
            closedAt = now;
        }
    }

    /** 이미 지난 모집은 재개하지 않으며 첫 업체 전달 전에도 미래의 공통 기한을 정할 수 있다. */
    public void extendDeadline(LocalDateTime next, LocalDateTime now) {
        next = AdminMaintenanceValidation.normalizeTime(next);
        now = AdminMaintenanceValidation.normalizeTime(now);
        requireState(!isDeleted()
                && (status == AdminMaintenanceRequestStatus.SUBMITTED
                        || status == AdminMaintenanceRequestStatus.COLLECTING));
        AdminMaintenanceValidation.require(next != null && now != null && !now.isBefore(submittedAt));
        requireState(!isDeadlineReached(now));
        AdminMaintenanceValidation.require(next.isAfter(now) && (closesAt == null || !next.isBefore(closesAt)));
        closesAt = next;
    }

    /**
     * 기한이 지난 요청을 예정 시각으로 종료한다. 전달·회신 기록 전에 저장 상태를 실효 상태와 맞추는 단계다. 사용자 경로와 정기 만료도
     * 같은 행을 마감하므로 공개 컬럼(상태·사유·종료 시각·처리 상태)에 남기는 값은 데이터 계약이다. 사용자 경로가 이 값을 어떻게 읽는지는
     * coreContractTest가 확인한다.
     */
    public void closeAtDeadline(LocalDateTime now) {
        now = AdminMaintenanceValidation.normalizeTime(now);
        requireState(!isDeleted() && status != AdminMaintenanceRequestStatus.DRAFT);
        if (status == AdminMaintenanceRequestStatus.CLOSED) return;
        AdminMaintenanceValidation.require(now != null && !now.isBefore(submittedAt));
        requireState(isDeadlineReached(now));
        closeReason = AdminMaintenanceCloseReason.DEADLINE;
        closedAt = closesAt;
        status = AdminMaintenanceRequestStatus.CLOSED;
        clearProcessing();
    }

    public boolean isRejected() {
        return closeReason == AdminMaintenanceCloseReason.REJECTED;
    }

    public boolean isDeadlineReached(LocalDateTime now) {
        return closesAt != null
                && !AdminMaintenanceValidation.normalizeTime(now).isBefore(closesAt);
    }

    /** 수동 종료가 예정 기한보다 이르면 실제 종료 시각을, 아니면 예정 기한을 회신 인정 기한으로 쓴다. */
    public LocalDateTime effectiveDeadline() {
        return closedAt != null && (closesAt == null || closedAt.isBefore(closesAt)) ? closedAt : closesAt;
    }

    public List<Long> getDraftVendorIds() {
        return List.copyOf(draftVendorIds);
    }

    private void requireState(boolean valid) {
        if (!valid) throw AdminException.of(AdminErrorCode.MAINTENANCE_STATE_CONFLICT);
    }

    private void clearProcessing() {
        processingStatus = null;
        processingReason = null;
        processingClosesAt = null;
        processingUpdatedAt = null;
        processingUpdatedByUserId = null;
    }
}
