package com.landy.usecases.maintenance.application.dto;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

import com.landy.usecases.maintenance.application.type.ExternalMaintenanceProcessingStatus;
import com.landy.usecases.maintenance.application.type.ExternalMaintenanceQuoteStatus;
import com.landy.usecases.maintenance.application.type.ExternalMaintenanceQuoteType;

public record MaintenanceQuoteDetail(
        Long quoteId,
        Long requestId,
        Long vendorId,
        String vendorName,
        ExternalMaintenanceQuoteStatus status,
        ExternalMaintenanceQuoteType quoteType,
        Long minAmount,
        Long maxAmount,
        Boolean travelFeeIncluded,
        Long travelFeeMin,
        Long travelFeeMax,
        Boolean materialsFeeIncluded,
        Long materialsFeeMin,
        Long materialsFeeMax,
        Long totalMinAmount,
        Long totalMaxAmount,
        List<LocalDate> availableDates,
        String conditions,
        String declineReason,
        LocalDateTime sentAt,
        LocalDateTime respondedAt,
        LocalDateTime recordedAt,
        ExternalMaintenanceProcessingStatus processingStatus,
        String processingReason,
        LocalDateTime processingUpdatedAt,
        int revision,
        LocalDateTime correctedAt) {

    public static MaintenanceQuoteDetail of(
            Long quoteId,
            Long requestId,
            Long vendorId,
            String vendorName,
            ExternalMaintenanceQuoteStatus status,
            ExternalMaintenanceQuoteType quoteType,
            Long minAmount,
            Long maxAmount,
            Boolean travelFeeIncluded,
            Long travelFeeMin,
            Long travelFeeMax,
            Boolean materialsFeeIncluded,
            Long materialsFeeMin,
            Long materialsFeeMax,
            Long totalMinAmount,
            Long totalMaxAmount,
            List<LocalDate> availableDates,
            String conditions,
            String declineReason,
            LocalDateTime sentAt,
            LocalDateTime respondedAt,
            LocalDateTime recordedAt,
            ExternalMaintenanceProcessingStatus processingStatus,
            String processingReason,
            LocalDateTime processingUpdatedAt,
            int revision,
            LocalDateTime correctedAt) {
        return new MaintenanceQuoteDetail(
                quoteId,
                requestId,
                vendorId,
                vendorName,
                status,
                quoteType,
                minAmount,
                maxAmount,
                travelFeeIncluded,
                travelFeeMin,
                travelFeeMax,
                materialsFeeIncluded,
                materialsFeeMin,
                materialsFeeMax,
                totalMinAmount,
                totalMaxAmount,
                availableDates,
                conditions,
                declineReason,
                sentAt,
                respondedAt,
                recordedAt,
                processingStatus,
                processingReason,
                processingUpdatedAt,
                revision,
                correctedAt);
    }
}
