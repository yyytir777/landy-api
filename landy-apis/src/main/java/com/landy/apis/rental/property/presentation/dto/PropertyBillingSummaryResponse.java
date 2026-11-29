package com.landy.apis.rental.property.presentation.dto;

import java.time.LocalDateTime;
import java.util.List;

import com.landy.usecases.rental.property.application.dto.PropertySummaryResponse;

public record PropertyBillingSummaryResponse(
        Long propertyId,
        String billingMonth,
        LocalDateTime calculatedAt,
        Long depositTotalAmount,
        Long totalAmount,
        Long paidAmount,
        Long unpaidAmount,
        Long scheduledAmount,
        Long overdueAmount,
        List<PropertyRentalContractSummary> tenants) {

    /** 선택 월의 실제 청구액을 유지하고 계약별 주기 어휘만 변환한다. */
    public static PropertyBillingSummaryResponse from(PropertySummaryResponse source) {
        if (source == null) {
            return null;
        }
        return new PropertyBillingSummaryResponse(
                source.propertyId(),
                source.billingMonth(),
                source.calculatedAt(),
                source.depositTotalAmount(),
                source.totalAmount(),
                source.paidAmount(),
                source.unpaidAmount(),
                source.scheduledAmount(),
                source.overdueAmount(),
                source.tenants().stream()
                        .map(PropertyRentalContractSummary::from)
                        .toList());
    }
}
