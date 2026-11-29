package com.landy.apis.rental.property.presentation.dto;

import java.time.LocalDate;

import io.swagger.v3.oas.annotations.media.Schema;

import com.landy.apis.rental.tenant.presentation.dto.LegacyRentBillingCycle;
import com.landy.usecases.rental.property.application.dto.PropertyTenantSummary;
import com.landy.usecases.rental.tenant.application.type.ExternalBillingTiming;
import com.landy.usecases.rental.tenant.application.type.ExternalContractType;
import com.landy.usecases.rental.tenant.application.type.ExternalTenantCollectionStatus;

/**
 * @deprecated {@link PropertyRentalContractSummary}를 사용한다.
 */
@Deprecated(forRemoval = true)
@Schema(deprecated = true)
public record LegacyPropertyTenantSummary(
        Long tenantId,
        Long propertyId,
        String roomNumber,
        String name,
        ExternalTenantCollectionStatus status,
        Long overdueAmount,
        Long outstandingAmount,
        Integer paymentDay,
        ExternalBillingTiming billingTiming,
        LegacyRentBillingCycle rentBillingCycle,
        LocalDate paymentDueDate,
        Integer overdueDays,
        Long rentAmount,
        Long maintenanceFee,
        Long totalMonthlyCharge,
        ExternalContractType contractType,
        Boolean parkingEnabled,
        String vehicleNumber) {

    public static LegacyPropertyTenantSummary from(PropertyTenantSummary source) {
        if (source == null) {
            return null;
        }
        return new LegacyPropertyTenantSummary(
                source.tenantId(),
                source.propertyId(),
                source.roomNumber(),
                source.name(),
                source.status(),
                source.overdueAmount(),
                source.outstandingAmount(),
                source.paymentDay(),
                source.billingTiming(),
                LegacyRentBillingCycle.from(source.rentBillingCycle()),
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
