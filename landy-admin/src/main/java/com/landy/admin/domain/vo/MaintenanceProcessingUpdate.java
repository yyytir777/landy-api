package com.landy.admin.domain.vo;

import java.time.LocalDateTime;

import com.landy.admin.domain.type.AdminMaintenanceProcessingStatus;

/** 운영 상태의 사유와 기한 입력을 정규화한다. 실제 기한 연장은 부모 요청에서 검증한다. */
public record MaintenanceProcessingUpdate(
        AdminMaintenanceProcessingStatus status, String reason, LocalDateTime closesAt) {

    public MaintenanceProcessingUpdate {
        AdminMaintenanceValidation.require(status != null);
        reason = reason == null ? null : reason.strip();
        if (reason != null && reason.isBlank()) reason = null;
        AdminMaintenanceValidation.length(reason, 1000);
        closesAt = AdminMaintenanceValidation.normalizeTime(closesAt);
        if (status == AdminMaintenanceProcessingStatus.REJECTED) AdminMaintenanceValidation.required(reason);
        if (status == AdminMaintenanceProcessingStatus.WAITING) AdminMaintenanceValidation.require(reason == null);
        AdminMaintenanceValidation.require((status == AdminMaintenanceProcessingStatus.DELAYED) == (closesAt != null));
    }
}
