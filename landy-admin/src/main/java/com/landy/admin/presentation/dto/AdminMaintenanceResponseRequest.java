package com.landy.admin.presentation.dto;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import com.landy.admin.domain.type.AdminMaintenanceQuoteStatus;
import com.landy.admin.domain.type.AdminMaintenanceQuoteType;
import com.landy.admin.domain.vo.MaintenanceQuoteResponse;

public record AdminMaintenanceResponseRequest(
        @NotNull AdminMaintenanceQuoteStatus status,
        AdminMaintenanceQuoteType quoteType,
        @NotNull LocalDateTime respondedAt,
        Long minAmount,
        Long maxAmount,
        Boolean travelFeeIncluded,
        Long travelFeeMin,
        Long travelFeeMax,
        Boolean materialsFeeIncluded,
        Long materialsFeeMin,
        Long materialsFeeMax,
        @Size(max = 30) List<@NotNull LocalDate> availableDates,
        @Size(max = 5000) String conditions,
        @Size(max = 1000) String declineReason,
        @Size(max = 5000) String operatorNote) {

    public MaintenanceQuoteResponse toData() {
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
}
