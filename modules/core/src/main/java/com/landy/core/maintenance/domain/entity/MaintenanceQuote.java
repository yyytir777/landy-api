package com.landy.core.maintenance.domain.entity;

import java.time.LocalDate;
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

import org.hibernate.annotations.ColumnDefault;
import org.hibernate.annotations.DynamicUpdate;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

import com.landy.core.global.entity.BaseEntity;
import com.landy.core.maintenance.domain.type.MaintenanceCloseReason;
import com.landy.core.maintenance.domain.type.MaintenanceProcessingStatus;
import com.landy.core.maintenance.domain.type.MaintenanceQuoteStatus;
import com.landy.core.maintenance.domain.type.MaintenanceQuoteType;
import com.landy.core.maintenance.domain.vo.MaintenanceValidation;

/**
 * 임대인 제출이 만들고 공개 조회·마감이 읽고 바꾸는 견적 행이다.
 *
 * <p>업체 전달·회신 기록과 정정은 운영자만 쓰므로 해당 컬럼은 읽기 전용으로 매핑한다. 같은 행의 관리자 매핑과 함께 쓰는
 * status·처리 컬럼은 요청 행 잠금 뒤에만 바꾸고, 변경한 컬럼만 UPDATE해 다른 매핑의 값을 덮어쓰지 않는다. 회신 가능 날짜와
 * 정정 버전은 행을 만들 때 초기값만 넣는다.
 */
@Entity
@Table(name = "maintenance_quotes")
@DynamicUpdate
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class MaintenanceQuote extends BaseEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "quote_id")
    private Long quoteId;

    @Column(name = "request_id", nullable = false)
    private Long requestId;

    @Column(name = "vendor_id", nullable = false)
    private Long vendorId;

    @Column(name = "vendor_name_snapshot", nullable = false, length = 200)
    private String vendorNameSnapshot;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 32)
    private MaintenanceQuoteStatus status;

    @Enumerated(EnumType.STRING)
    @Column(name = "processing_status", length = 32)
    private MaintenanceProcessingStatus processingStatus;

    @Column(name = "processing_reason", length = 1000)
    private String processingReason;

    @Column(name = "processing_updated_at")
    private LocalDateTime processingUpdatedAt;

    @Column(name = "sent_at", insertable = false, updatable = false)
    private LocalDateTime sentAt;

    @Column(name = "responded_at", insertable = false, updatable = false)
    private LocalDateTime respondedAt;

    @Column(name = "recorded_at", insertable = false, updatable = false)
    private LocalDateTime recordedAt;

    @Enumerated(EnumType.STRING)
    @Column(name = "quote_type", length = 32, insertable = false, updatable = false)
    private MaintenanceQuoteType quoteType;

    @Column(name = "min_amount", insertable = false, updatable = false)
    private Long minAmount;

    @Column(name = "max_amount", insertable = false, updatable = false)
    private Long maxAmount;

    @Column(name = "travel_fee_included", insertable = false, updatable = false)
    private Boolean travelFeeIncluded;

    @Column(name = "travel_fee_min", insertable = false, updatable = false)
    private Long travelFeeMin;

    @Column(name = "travel_fee_max", insertable = false, updatable = false)
    private Long travelFeeMax;

    @Column(name = "materials_fee_included", insertable = false, updatable = false)
    private Boolean materialsFeeIncluded;

    @Column(name = "materials_fee_min", insertable = false, updatable = false)
    private Long materialsFeeMin;

    @Column(name = "materials_fee_max", insertable = false, updatable = false)
    private Long materialsFeeMax;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "available_dates", nullable = false, updatable = false, columnDefinition = "jsonb")
    private List<LocalDate> availableDates;

    @Column(name = "conditions", length = 5000, insertable = false, updatable = false)
    private String conditions;

    @Column(name = "decline_reason", length = 1000, insertable = false, updatable = false)
    private String declineReason;

    @ColumnDefault("0")
    @Column(name = "revision", nullable = false, updatable = false)
    private int revision;

    @Column(name = "corrected_at", insertable = false, updatable = false)
    private LocalDateTime correctedAt;

    public static MaintenanceQuote createPending(Long requestId, Long vendorId, String vendorNameSnapshot) {
        MaintenanceValidation.require(requestId != null && requestId > 0 && vendorId != null && vendorId > 0);
        MaintenanceValidation.required(vendorNameSnapshot);
        MaintenanceValidation.length(vendorNameSnapshot, 200);
        MaintenanceQuote quote = new MaintenanceQuote();
        quote.requestId = requestId;
        quote.vendorId = vendorId;
        quote.vendorNameSnapshot = vendorNameSnapshot;
        quote.status = MaintenanceQuoteStatus.PENDING_DISPATCH;
        quote.processingStatus = MaintenanceProcessingStatus.WAITING;
        quote.availableDates = List.of();
        return quote;
    }

    public boolean isRejected() {
        return processingStatus == MaintenanceProcessingStatus.REJECTED;
    }

    /**
     * 요청 종료 사유를 아직 회신이 없는 견적에 반영한다. 관리자 매핑의 처리 입력 기한·기록자는 처리 상태가 있을 때만 의미가
     * 있으므로 이 매핑은 공개 처리 정보만 지운다.
     */
    public void closeUnanswered(MaintenanceCloseReason reason) {
        MaintenanceValidation.require(reason != null);
        if (status == MaintenanceQuoteStatus.PENDING_DISPATCH || status == MaintenanceQuoteStatus.WAITING) {
            status = reason == MaintenanceCloseReason.DEADLINE
                    ? MaintenanceQuoteStatus.EXPIRED
                    : MaintenanceQuoteStatus.CLOSED;
            clearProcessing();
        }
    }

    public List<LocalDate> getAvailableDates() {
        return List.copyOf(availableDates);
    }

    private void clearProcessing() {
        processingStatus = null;
        processingReason = null;
        processingUpdatedAt = null;
    }
}
