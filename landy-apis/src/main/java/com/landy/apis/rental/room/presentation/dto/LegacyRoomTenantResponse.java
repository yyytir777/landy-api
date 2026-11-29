package com.landy.apis.rental.room.presentation.dto;

import java.time.LocalDate;

import io.swagger.v3.oas.annotations.media.Schema;

import com.landy.apis.rental.tenant.presentation.dto.LegacyRentBillingCycle;
import com.landy.usecases.rental.room.application.dto.RoomTenantResponse;
import com.landy.usecases.rental.tenant.application.type.ExternalBillingTiming;
import com.landy.usecases.rental.tenant.application.type.ExternalContractType;
import com.landy.usecases.rental.tenant.application.type.ExternalTenantContractStatus;

/**
 * @deprecated {@link RoomRentalContractResponse}를 사용한다.
 */
@Deprecated(forRemoval = true)
@Schema(deprecated = true)
public record LegacyRoomTenantResponse(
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
        ExternalTenantContractStatus contractStatus,
        ExternalContractType contractType,
        Boolean parkingEnabled,
        String vehicleNumber) {

    public static LegacyRoomTenantResponse from(RoomTenantResponse source) {
        if (source == null) {
            return null;
        }
        return new LegacyRoomTenantResponse(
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
                source.contractStatus(),
                source.contractType(),
                source.parkingEnabled(),
                source.vehicleNumber());
    }
}
