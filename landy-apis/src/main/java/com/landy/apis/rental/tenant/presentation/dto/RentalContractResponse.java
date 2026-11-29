package com.landy.apis.rental.tenant.presentation.dto;

import java.time.LocalDate;

import com.landy.usecases.rental.tenant.application.dto.TenantResponse;
import com.landy.usecases.rental.tenant.application.dto.UpdateTenantResponse;
import com.landy.usecases.rental.tenant.application.type.ExternalBillingCycle;
import com.landy.usecases.rental.tenant.application.type.ExternalBillingTiming;
import com.landy.usecases.rental.tenant.application.type.ExternalContractType;

public record RentalContractResponse(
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
        ExternalBillingCycle rentChargeFrequency,
        LocalDate startDate,
        LocalDate endDate,
        Boolean notifyEnabled,
        String billingPolicyEffectiveFromMonth,
        ExternalContractType contractType,
        Boolean parkingEnabled,
        String vehicleNumber,
        Boolean dueAlimtalkEnabled) {

    public static RentalContractResponse from(TenantResponse source) {
        if (source == null) {
            return null;
        }
        return new RentalContractResponse(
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
                source.rentBillingCycle(),
                source.startDate(),
                source.endDate(),
                source.notifyEnabled(),
                source.billingPolicyEffectiveFromMonth(),
                source.contractType(),
                source.parkingEnabled(),
                source.vehicleNumber(),
                source.dueAlimtalkEnabled());
    }

    public static RentalContractResponse from(UpdateTenantResponse source) {
        if (source == null) {
            return null;
        }
        return new RentalContractResponse(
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
                source.rentBillingCycle(),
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
