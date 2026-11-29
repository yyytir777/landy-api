package com.landy.apis.rental.tenant.presentation.dto;

import java.time.LocalDate;
import java.time.LocalDateTime;

import io.swagger.v3.oas.annotations.media.Schema;

import com.landy.usecases.rental.tenant.application.dto.TenantSummaryResponse;
import com.landy.usecases.rental.tenant.application.type.ExternalBillingTiming;
import com.landy.usecases.rental.tenant.application.type.ExternalTenantCollectionStatus;

/**
 * @deprecated {@link RentalContractSummaryResponse}를 사용한다.
 */
@Deprecated(forRemoval = true)
@Schema(deprecated = true)
public record LegacyTenantSummaryResponse(
        Long tenantId,
        String billingMonth,
        LocalDateTime calculatedAt,
        ExternalTenantCollectionStatus status,
        Long depositAmount,
        Long rentAmount,
        Long maintenanceFee,
        Long totalMonthlyCharge,
        Integer paymentDay,
        ExternalBillingTiming billingTiming,
        LegacyRentBillingCycle rentBillingCycle,
        LocalDate paymentDueDate,
        Long paidAmount,
        Long remainingAmount,
        Long statusAmount) {

    public static LegacyTenantSummaryResponse from(TenantSummaryResponse source) {
        if (source == null) {
            return null;
        }
        return new LegacyTenantSummaryResponse(
                source.tenantId(),
                source.billingMonth(),
                source.calculatedAt(),
                source.status(),
                source.depositAmount(),
                source.rentAmount(),
                source.maintenanceFee(),
                source.totalMonthlyCharge(),
                source.paymentDay(),
                source.billingTiming(),
                LegacyRentBillingCycle.from(source.rentBillingCycle()),
                source.paymentDueDate(),
                source.paidAmount(),
                source.remainingAmount(),
                source.statusAmount());
    }
}
