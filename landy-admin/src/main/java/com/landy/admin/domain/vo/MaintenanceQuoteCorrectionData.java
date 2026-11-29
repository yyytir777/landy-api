package com.landy.admin.domain.vo;

/** 정정은 화면에서 읽은 버전과 사유, 변경 후 회신 전체를 함께 전달한다. */
public record MaintenanceQuoteCorrectionData(int expectedRevision, String reason, MaintenanceQuoteResponse response) {

    public MaintenanceQuoteCorrectionData {
        AdminMaintenanceValidation.require(expectedRevision >= 0 && response != null);
        reason = reason == null ? null : reason.strip();
        AdminMaintenanceValidation.required(reason);
        AdminMaintenanceValidation.length(reason, 1000);
    }
}
