package com.landy.apis.rental.property.presentation.dto;

import java.time.LocalDate;

import com.landy.usecases.rental.property.application.dto.PropertyTenantSummary;
import com.landy.usecases.rental.tenant.application.type.ExternalBillingCycle;
import com.landy.usecases.rental.tenant.application.type.ExternalBillingTiming;
import com.landy.usecases.rental.tenant.application.type.ExternalContractType;
import com.landy.usecases.rental.tenant.application.type.ExternalTenantCollectionStatus;

public record PropertyRentalContractSummary(
        Long tenantId,
        Long propertyId,
        String roomNumber,
        String name,
        ExternalTenantCollectionStatus status,
        Long overdueAmount,
        Long outstandingAmount,
        Integer paymentDay,
        ExternalBillingTiming billingTiming,
        ExternalBillingCycle rentChargeFrequency,
        LocalDate paymentDueDate,
        Integer overdueDays,
        Long rentAmount,
        Long maintenanceFee,
        Long totalMonthlyCharge,
        ExternalContractType contractType,
        Boolean parkingEnabled,
        String vehicleNumber) {

    public static PropertyRentalContractSummary from(PropertyTenantSummary source) {
        if (source == null) {
            return null;
        }
        return new PropertyRentalContractSummary(
                source.tenantId(),
                source.propertyId(),
                source.roomNumber(),
                source.name(),
                source.status(),
                source.overdueAmount(),
                source.outstandingAmount(),
                source.paymentDay(),
                source.billingTiming(),
                source.rentBillingCycle(),
                source.paymentDueDate(),
                source.overdueDays(),
                source.rentAmount(),
                source.maintenanceFee(),
                source.totalMonthlyCharge(),
                source.contractType(),
                source.parkingEnabled(),
                source.vehicleNumber());
    }
}
