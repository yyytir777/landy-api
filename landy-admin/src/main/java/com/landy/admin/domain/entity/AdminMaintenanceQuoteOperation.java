package com.landy.admin.domain.entity;

import java.time.LocalDate;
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

import org.hibernate.annotations.ColumnDefault;
import org.hibernate.annotations.DynamicUpdate;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

import com.landy.admin.domain.type.AdminMaintenanceCloseReason;
import com.landy.admin.domain.type.AdminMaintenanceProcessingStatus;
import com.landy.admin.domain.type.AdminMaintenanceQuoteStatus;
import com.landy.admin.domain.type.AdminMaintenanceQuoteType;
import com.landy.admin.domain.type.MaintenanceDeliveryChannel;
import com.landy.admin.domain.type.MaintenanceEntrySource;
import com.landy.admin.domain.vo.AdminMaintenanceValidation;
import com.landy.admin.domain.vo.MaintenanceProcessingUpdate;
import com.landy.admin.domain.vo.MaintenanceQuoteResponse;
import com.landy.admin.global.entity.AdminBaseEntity;
import com.landy.admin.global.exception.AdminErrorCode;
import com.landy.admin.global.exception.AdminException;

/**
 * 운영자가 읽고 기록하는 maintenance_quotes 행이다. 견적 행 생성과 사용자 마감은 사용자 경로가 소유하고, 이 매핑은 관리자 목록·상세의
 * 조회와 업체 전달·회신 기록, 회신 정정, 업체별 처리 상태와 그 감사 정보를 기록한다.
 *
 * <p>관리자는 견적 행을 만들지 않으므로 업무 컬럼을 insert에서 제외하고 persist하지 않는다. 사용자 경로와 함께 쓰는 status·처리 컬럼은
 * 부모 요청 행을 잠근 뒤에만 바꾸고 변경한 컬럼만 UPDATE한다. 같은 테이블의 다른 매핑과 테스트 H2 스키마를 함께 만들고 운영은
 * 스키마를 검증만 하므로 컬럼 정의는 사용자 경로 매핑과 글자까지 같게 둔다.
 */
@Entity(name = "AdminMaintenanceQuoteOperation")
@Table(name = "maintenance_quotes")
@DynamicUpdate
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class AdminMaintenanceQuoteOperation extends AdminBaseEntity {

    // 관리자는 행을 만들지 않는다. 생성 전략은 스키마 생성 시 사용자 경로 매핑과 같은 IDENTITY 키를 유지하려고 맞춘다.
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "quote_id")
    private Long quoteId;

    @Column(name = "request_id", nullable = false, insertable = false, updatable = false)
    private Long requestId;

    // 업체와 제출 당시 업체 이름은 제출이 정하며, 이후 업체 원장이 바뀌어도 상세는 이 스냅샷을 보여 준다.
    @Column(name = "vendor_id", nullable = false, insertable = false, updatable = false)
    private Long vendorId;

    @Column(name = "vendor_name_snapshot", nullable = false, length = 200, insertable = false, updatable = false)
    private String vendorNameSnapshot;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 32, insertable = false)
    private AdminMaintenanceQuoteStatus status;

    @Enumerated(EnumType.STRING)
    @Column(name = "processing_status", length = 32, insertable = false)
    private AdminMaintenanceProcessingStatus processingStatus;

    @Column(name = "processing_reason", length = 1000, insertable = false)
    private String processingReason;

    // 공통 모집 기한과 독립적인 마지막 처리 입력으로 동일 재시도를 판별한다. 처리 상태가 있을 때만 의미가 있다.
    @Column(name = "processing_closes_at", insertable = false)
    private LocalDateTime processingClosesAt;

    @Column(name = "processing_updated_at", insertable = false)
    private LocalDateTime processingUpdatedAt;

    @Column(name = "processing_updated_by_user_id", insertable = false)
    private Long processingUpdatedByUserId;

    @Column(name = "sent_at", insertable = false)
    private LocalDateTime sentAt;

    @Column(name = "sent_by_user_id", insertable = false)
    private Long sentByUserId;

    @Enumerated(EnumType.STRING)
    @Column(name = "delivery_channel", length = 32, insertable = false)
    private MaintenanceDeliveryChannel deliveryChannel;

    @Column(name = "responded_at", insertable = false)
    private LocalDateTime respondedAt;

    @Column(name = "recorded_at", insertable = false)
    private LocalDateTime recordedAt;

    @Column(name = "recorded_by_user_id", insertable = false)
    private Long recordedByUserId;

    @Enumerated(EnumType.STRING)
    @Column(name = "entry_source", length = 32, insertable = false)
    private MaintenanceEntrySource entrySource;

    @Enumerated(EnumType.STRING)
    @Column(name = "quote_type", length = 32, insertable = false)
    private AdminMaintenanceQuoteType quoteType;

    @Column(name = "min_amount", insertable = false)
    private Long minAmount;

    @Column(name = "max_amount", insertable = false)
    private Long maxAmount;

    @Column(name = "travel_fee_included", insertable = false)
    private Boolean travelFeeIncluded;

    @Column(name = "travel_fee_min", insertable = false)
    private Long travelFeeMin;

    @Column(name = "travel_fee_max", insertable = false)
    private Long travelFeeMax;

    @Column(name = "materials_fee_included", insertable = false)
    private Boolean materialsFeeIncluded;

    @Column(name = "materials_fee_min", insertable = false)
    private Long materialsFeeMin;

    @Column(name = "materials_fee_max", insertable = false)
    private Long materialsFeeMax;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "available_dates", nullable = false, columnDefinition = "jsonb", insertable = false)
    private List<LocalDate> availableDates;

    @Column(name = "conditions", length = 5000, insertable = false)
    private String conditions;

    @Column(name = "decline_reason", length = 1000, insertable = false)
    private String declineReason;

    @Column(name = "operator_note", length = 5000, insertable = false)
    private String operatorNote;

    @ColumnDefault("0")
    @Column(name = "revision", nullable = false, insertable = false)
    private int revision;

    @Column(name = "corrected_at", insertable = false)
    private LocalDateTime correctedAt;

    /** 요청 상태/마감 검증은 같은 요청 잠금을 잡은 호출 작업이 먼저 수행한다. 기존 전달의 동일 재시도는 보존한다. */
    public void recordDelivery(
            LocalDateTime sentAt,
            MaintenanceDeliveryChannel channel,
            Long actorId,
            LocalDateTime submittedAt,
            LocalDateTime now) {
        sentAt = AdminMaintenanceValidation.normalizeTime(sentAt);
        submittedAt = AdminMaintenanceValidation.normalizeTime(submittedAt);
        now = AdminMaintenanceValidation.normalizeTime(now);
        requireState(!isDeleted() && !isRejected());
        if (this.sentAt != null) {
            requireState(Objects.equals(this.sentAt, sentAt) && deliveryChannel == channel);
            return;
        }
        requireState(status == AdminMaintenanceQuoteStatus.PENDING_DISPATCH);
        AdminMaintenanceValidation.require(sentAt != null
                && submittedAt != null
                && now != null
                && channel != null
                && actorId != null
                && actorId > 0
                && !sentAt.isBefore(submittedAt)
                && !sentAt.isAfter(now));
        this.sentAt = sentAt;
        sentByUserId = actorId;
        deliveryChannel = channel;
        status = AdminMaintenanceQuoteStatus.WAITING;
    }

    /** 유효 기한 안에 받은 실제 회신은 종료 뒤 입력할 수 있으며 최초 등록자와 등록 시각은 불변이다. */
    public void recordResponse(
            MaintenanceQuoteResponse response, Long actorId, LocalDateTime effectiveDeadline, LocalDateTime now) {
        effectiveDeadline = AdminMaintenanceValidation.normalizeTime(effectiveDeadline);
        now = AdminMaintenanceValidation.normalizeTime(now);
        requireState(!isDeleted() && !isRejected());
        AdminMaintenanceValidation.require(response != null);
        if (status == AdminMaintenanceQuoteStatus.RECEIVED || status == AdminMaintenanceQuoteStatus.DECLINED) {
            requireState(response.equals(responseData()));
            return;
        }
        requireState(sentAt != null
                && (status == AdminMaintenanceQuoteStatus.WAITING
                        || status == AdminMaintenanceQuoteStatus.EXPIRED
                        || status == AdminMaintenanceQuoteStatus.CLOSED));
        AdminMaintenanceValidation.require(actorId != null
                && actorId > 0
                && now != null
                && effectiveDeadline != null
                && !response.respondedAt().isBefore(sentAt)
                && !response.respondedAt().isAfter(now)
                && !response.respondedAt().isAfter(effectiveDeadline));
        applyResponse(response);
        recordedAt = now;
        recordedByUserId = actorId;
        entrySource = MaintenanceEntrySource.OPERATOR;
        clearProcessing();
    }

    /** 기존 회신의 오입력만 정정하며 최초 전달·등록 감사 정보와 당시 회신 가능 기한은 보존한다. */
    public void correctResponse(
            MaintenanceQuoteResponse response,
            int expectedRevision,
            LocalDateTime effectiveDeadline,
            LocalDateTime now) {
        effectiveDeadline = AdminMaintenanceValidation.normalizeTime(effectiveDeadline);
        now = AdminMaintenanceValidation.normalizeTime(now);
        requireState(!isDeleted()
                && !isRejected()
                && (status == AdminMaintenanceQuoteStatus.RECEIVED || status == AdminMaintenanceQuoteStatus.DECLINED)
                && revision == expectedRevision
                && revision < Integer.MAX_VALUE);
        AdminMaintenanceValidation.require(response != null
                && now != null
                && effectiveDeadline != null
                && !now.isBefore(recordedAt)
                && (correctedAt == null || !now.isBefore(correctedAt))
                && !response.respondedAt().isBefore(sentAt)
                && !response.respondedAt().isAfter(recordedAt)
                && !response.respondedAt().isAfter(effectiveDeadline));
        requireState(!response.equals(responseData()));
        applyResponse(response);
        revision++;
        correctedAt = now;
    }

    private void applyResponse(MaintenanceQuoteResponse response) {
        status = response.status();
        quoteType = response.quoteType();
        respondedAt = response.respondedAt();
        minAmount = response.minAmount();
        maxAmount = response.maxAmount();
        travelFeeIncluded = response.travelFeeIncluded();
        travelFeeMin = response.travelFeeMin();
        travelFeeMax = response.travelFeeMax();
        materialsFeeIncluded = response.materialsFeeIncluded();
        materialsFeeMin = response.materialsFeeMin();
        materialsFeeMax = response.materialsFeeMax();
        availableDates = response.availableDates();
        conditions = response.conditions();
        declineReason = response.declineReason();
        operatorNote = response.operatorNote();
    }

    /** 부모 잠금과 기한 검증 후 호출한다. 업체 반려는 실제 거절 회신과 별개의 운영 결정이다. */
    public void changeProcessing(MaintenanceProcessingUpdate data, Long actor, LocalDateTime now) {
        now = AdminMaintenanceValidation.normalizeTime(now);
        requireState(!isDeleted());
        AdminMaintenanceValidation.require(
                data != null && actor != null && actor > 0 && now != null && (sentAt == null || !now.isBefore(sentAt)));
        if (isRejected()) {
            requireState(data.status() == AdminMaintenanceProcessingStatus.REJECTED
                    && Objects.equals(processingReason, data.reason()));
            return;
        }
        requireState(status == AdminMaintenanceQuoteStatus.PENDING_DISPATCH
                || status == AdminMaintenanceQuoteStatus.WAITING);
        if (hasSameProcessingUpdate(data)) return;
        processingStatus = data.status();
        processingReason = data.reason();
        processingClosesAt = data.closesAt();
        processingUpdatedAt = now;
        processingUpdatedByUserId = actor;
        if (data.status() == AdminMaintenanceProcessingStatus.REJECTED) status = AdminMaintenanceQuoteStatus.CLOSED;
    }

    /**
     * 요청 종료 사유를 아직 회신이 없는 견적에 반영한다. 전달·회신 기록 전에 저장 상태를 맞추는 단계다. 기한 마감이면 만료, 그 밖의
     * 종료면 종료로 남기며 사용자 경로가 이 상태를 그대로 읽으므로 저장 값은 데이터 계약이다.
     */
    public void closeUnanswered(AdminMaintenanceCloseReason reason) {
        AdminMaintenanceValidation.require(reason != null);
        if (status == AdminMaintenanceQuoteStatus.PENDING_DISPATCH || status == AdminMaintenanceQuoteStatus.WAITING) {
            status = reason == AdminMaintenanceCloseReason.DEADLINE
                    ? AdminMaintenanceQuoteStatus.EXPIRED
                    : AdminMaintenanceQuoteStatus.CLOSED;
            clearProcessing();
        }
    }

    public boolean isRejected() {
        return processingStatus == AdminMaintenanceProcessingStatus.REJECTED;
    }

    /** 다른 작업이 공통 기한을 늘려도 마지막 처리 입력의 재시도는 기한을 다시 변경하지 않는다. */
    public boolean hasSameProcessingUpdate(MaintenanceProcessingUpdate data) {
        return processingStatus == data.status()
                && Objects.equals(processingReason, data.reason())
                && Objects.equals(processingClosesAt, data.closesAt());
    }

    public MaintenanceQuoteResponse responseData() {
        if (respondedAt == null) return null;
        return new MaintenanceQuoteResponse(
                status,
                quoteType,
                respondedAt,
                minAmount,
                maxAmount,
                travelFeeIncluded,
                travelFeeMin,
                travelFeeMax,
                materialsFeeIncluded,
                materialsFeeMin,
                materialsFeeMax,
                availableDates,
                conditions,
                declineReason,
                operatorNote);
    }

    public List<LocalDate> getAvailableDates() {
        return List.copyOf(availableDates);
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
