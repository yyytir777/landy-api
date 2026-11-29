package com.landy.apis.rental.room.presentation.dto;

import java.time.LocalDate;

import com.landy.usecases.rental.room.application.dto.RoomTenantResponse;
import com.landy.usecases.rental.tenant.application.type.ExternalBillingCycle;
import com.landy.usecases.rental.tenant.application.type.ExternalBillingTiming;
import com.landy.usecases.rental.tenant.application.type.ExternalContractType;
import com.landy.usecases.rental.tenant.application.type.ExternalTenantContractStatus;

public record RoomRentalContractResponse(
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
        ExternalTenantContractStatus contractStatus,
        ExternalContractType contractType,
        Boolean parkingEnabled,
        String vehicleNumber) {

    public static RoomRentalContractResponse from(RoomTenantResponse source) {
        if (source == null) {
            return null;
        }
        return new RoomRentalContractResponse(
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
                source.contractStatus(),
                source.contractType(),
                source.parkingEnabled(),
                source.vehicleNumber());
    }
}
