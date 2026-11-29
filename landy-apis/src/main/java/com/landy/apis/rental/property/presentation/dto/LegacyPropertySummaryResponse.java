package com.landy.apis.rental.property.presentation.dto;

import java.time.LocalDateTime;
import java.util.List;

import io.swagger.v3.oas.annotations.media.Schema;

import com.landy.usecases.rental.property.application.dto.PropertySummaryResponse;

/**
 * @deprecated {@link PropertyBillingSummaryResponse}를 사용한다.
 */
@Deprecated(forRemoval = true)
@Schema(deprecated = true)
public record LegacyPropertySummaryResponse(
        Long propertyId,
        String billingMonth,
        LocalDateTime calculatedAt,
        Long depositTotalAmount,
        Long totalAmount,
        Long paidAmount,
        Long unpaidAmount,
        Long scheduledAmount,
        Long overdueAmount,
        List<LegacyPropertyTenantSummary> tenants) {

    /** 선택 월의 실제 청구액을 유지하고 계약별 주기 어휘만 변환한다. */
    public static LegacyPropertySummaryResponse from(PropertySummaryResponse source) {
        if (source == null) {
            return null;
        }
        return new LegacyPropertySummaryResponse(
                source.propertyId(),
                source.billingMonth(),
                source.calculatedAt(),
                source.depositTotalAmount(),
                source.totalAmount(),
                source.paidAmount(),
                source.unpaidAmount(),
                source.scheduledAmount(),
                source.overdueAmount(),
                source.tenants().stream().map(LegacyPropertyTenantSummary::from).toList());
    }
}
