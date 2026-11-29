package com.landy.admin.domain.entity;

import java.time.LocalDateTime;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

import com.landy.admin.domain.vo.AdminMaintenanceValidation;
import com.landy.admin.domain.vo.MaintenanceQuoteResponse;
import com.landy.admin.global.entity.AdminBaseEntity;

/**
 * 정정 전후 회신과 운영자 사유를 보존하는 불변 이력이다. 관리자 정정만 기록하며, 소유자 탈퇴 시에는 탈퇴 정리가 원장과 함께 SQL로
 * soft delete한다.
 */
@Entity(name = "AdminMaintenanceQuoteCorrectionHistory")
@Table(name = "maintenance_quote_corrections")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class AdminMaintenanceQuoteCorrectionHistory extends AdminBaseEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "correction_id", updatable = false)
    private Long correctionId;

    @Column(name = "request_id", nullable = false, updatable = false)
    private Long requestId;

    @Column(name = "quote_id", nullable = false, updatable = false)
    private Long quoteId;

    @Column(name = "revision", nullable = false, updatable = false)
    private int revision;

    @Column(name = "reason", nullable = false, updatable = false, length = 1000)
    private String reason;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "before_response", nullable = false, updatable = false, columnDefinition = "jsonb")
    private MaintenanceQuoteResponse beforeResponse;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "after_response", nullable = false, updatable = false, columnDefinition = "jsonb")
    private MaintenanceQuoteResponse afterResponse;

    @Column(name = "corrected_at", nullable = false, updatable = false)
    private LocalDateTime correctedAt;

    @Column(name = "corrected_by_user_id", nullable = false, updatable = false)
    private Long correctedByUserId;

    public static AdminMaintenanceQuoteCorrectionHistory record(
            Long requestId,
            Long quoteId,
            int revision,
            String reason,
            MaintenanceQuoteResponse before,
            MaintenanceQuoteResponse after,
            Long actor,
            LocalDateTime now) {
        reason = reason == null ? null : reason.strip();
        now = AdminMaintenanceValidation.normalizeTime(now);
        AdminMaintenanceValidation.required(reason);
        AdminMaintenanceValidation.length(reason, 1000);
        AdminMaintenanceValidation.require(requestId != null
                && requestId > 0
                && quoteId != null
                && quoteId > 0
                && revision > 0
                && before != null
                && after != null
                && !before.equals(after)
                && actor != null
                && actor > 0
                && now != null);
        AdminMaintenanceQuoteCorrectionHistory correction = new AdminMaintenanceQuoteCorrectionHistory();
        correction.requestId = requestId;
        correction.quoteId = quoteId;
        correction.revision = revision;
        correction.reason = reason;
        correction.beforeResponse = before;
        correction.afterResponse = after;
        correction.correctedAt = now;
        correction.correctedByUserId = actor;
        return correction;
    }
}
