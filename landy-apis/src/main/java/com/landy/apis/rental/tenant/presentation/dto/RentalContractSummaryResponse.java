package com.landy.apis.rental.tenant.presentation.dto;

import java.time.LocalDate;
import java.time.LocalDateTime;

import com.landy.usecases.rental.tenant.application.dto.TenantSummaryResponse;
import com.landy.usecases.rental.tenant.application.type.ExternalBillingCycle;
import com.landy.usecases.rental.tenant.application.type.ExternalBillingTiming;
import com.landy.usecases.rental.tenant.application.type.ExternalTenantCollectionStatus;

public record RentalContractSummaryResponse(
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
        ExternalBillingCycle rentChargeFrequency,
        LocalDate paymentDueDate,
        Long paidAmount,
        Long remainingAmount,
        Long statusAmount) {

    public static RentalContractSummaryResponse from(TenantSummaryResponse source) {
        if (source == null) {
            return null;
        }
        return new RentalContractSummaryResponse(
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
                source.rentBillingCycle(),
                source.paymentDueDate(),
                source.paidAmount(),
                source.remainingAmount(),
                source.statusAmount());
    }
}
