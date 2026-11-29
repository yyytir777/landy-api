package com.landy.usecases.rental.room.application.dto;

import java.time.LocalDate;

import com.landy.usecases.rental.tenant.application.type.ExternalBillingCycle;
import com.landy.usecases.rental.tenant.application.type.ExternalBillingTiming;
import com.landy.usecases.rental.tenant.application.type.ExternalContractType;
import com.landy.usecases.rental.tenant.application.type.ExternalTenantContractStatus;

public record RoomTenantResponse(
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
        /**
         * 기존 호실 임차인 DTO에 추가된 청구 시점이다. PREPAID는 귀속월 당월, POSTPAID는 귀속월
         * 다음 달에 paymentDay를 월말 보정해 dueDate를 계산한다.
         */
        ExternalBillingTiming billingTiming,
        /** 기존 호실 임차인 DTO에 추가된 임대료 청구 주기다. ONE_TIME이면 rentPrice가 계약 총액이다. */
        ExternalBillingCycle rentBillingCycle,
        LocalDate startDate,
        LocalDate endDate,
        Boolean notifyEnabled,
        String billingPolicyEffectiveFromMonth,
        ExternalTenantContractStatus contractStatus,
        ExternalContractType contractType,
        Boolean parkingEnabled,
        String vehicleNumber) {

    public static RoomTenantResponse of(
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
            ExternalBillingCycle rentBillingCycle,
            LocalDate startDate,
            LocalDate endDate,
            Boolean notifyEnabled,
            String billingPolicyEffectiveFromMonth,
            ExternalTenantContractStatus contractStatus,
            ExternalContractType contractType,
            Boolean parkingEnabled,
            String vehicleNumber) {
        return new RoomTenantResponse(
                tenantId,
                propertyId,
                roomId,
                name,
                roomNumber,
                phone,
                rentPrice,
                maintenanceFee,
                depositAmount,
                paymentDay,
                billingTiming,
                rentBillingCycle,
                startDate,
                endDate,
                notifyEnabled,
                billingPolicyEffectiveFromMonth,
                contractStatus,
                contractType,
                parkingEnabled,
                vehicleNumber);
    }
}
