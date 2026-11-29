package com.landy.apis.rental.tenant.presentation.dto;

import java.time.LocalDate;

import io.swagger.v3.oas.annotations.media.Schema;

import com.landy.usecases.rental.tenant.application.dto.TenantResponse;
import com.landy.usecases.rental.tenant.application.dto.UpdateTenantResponse;
import com.landy.usecases.rental.tenant.application.type.ExternalBillingTiming;
import com.landy.usecases.rental.tenant.application.type.ExternalContractType;

/**
 * @deprecated {@link RentalContractResponse}를 사용한다.
 */
@Deprecated(forRemoval = true)
@Schema(deprecated = true)
public record LegacyTenantResponse(
        Long tenantId,
        Long propertyId,
        Long roomId,
        String name,
        String roomNumber,
        String phone,
        Long rentPrice,
        Long maintenanceFee,
        Long depositAmount,
        Integer paymentDay,
        ExternalBillingTiming billingTiming,
        LegacyRentBillingCycle rentBillingCycle,
        LocalDate startDate,
        LocalDate endDate,
        Boolean notifyEnabled,
        String billingPolicyEffectiveFromMonth,
        ExternalContractType contractType,
        Boolean parkingEnabled,
        String vehicleNumber,
        Boolean dueAlimtalkEnabled) {

    public static LegacyTenantResponse from(TenantResponse source) {
        if (source == null) {
            return null;
        }
        return new LegacyTenantResponse(
                source.tenantId(),
                source.propertyId(),
                source.roomId(),
                source.name(),
                source.roomNumber(),
                source.phone(),
                source.rentPrice(),
                source.maintenanceFee(),
                source.depositAmount(),
                source.paymentDay(),
                source.billingTiming(),
                LegacyRentBillingCycle.from(source.rentBillingCycle()),
                source.startDate(),
                source.endDate(),
                source.notifyEnabled(),
                source.billingPolicyEffectiveFromMonth(),
                source.contractType(),
                source.parkingEnabled(),
                source.vehicleNumber(),
                source.dueAlimtalkEnabled());
    }

    public static LegacyTenantResponse from(UpdateTenantResponse source) {
        if (source == null) {
            return null;
        }
        return new LegacyTenantResponse(
                source.tenantId(),
                source.propertyId(),
                source.roomId(),
                source.name(),
                source.roomNumber(),
                source.phone(),
                source.rentPrice(),
                source.maintenanceFee(),
                source.depositAmount(),
                source.paymentDay(),
                source.billingTiming(),
                LegacyRentBillingCycle.from(source.rentBillingCycle()),
                source.startDate(),
                source.endDate(),
                source.notifyEnabled(),
                source.billingPolicyEffectiveFromMonth(),
                source.contractType(),
                source.parkingEnabled(),
                source.vehicleNumber(),
                source.dueAlimtalkEnabled());
    }
}
