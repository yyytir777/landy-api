package com.landy.usecases.rental.property.application.dto;

import java.time.LocalDateTime;
import java.util.List;

public record PropertySummaryResponse(
        Long propertyId,
        String billingMonth,
        LocalDateTime calculatedAt,
        Long depositTotalAmount,
        Long totalAmount,
        Long paidAmount,
        Long unpaidAmount,
        Long scheduledAmount,
        Long overdueAmount,
        List<PropertyTenantSummary> tenants) {}
