package com.landy.usecases.rental.tenant.application.dto;

import java.time.LocalDate;

import com.landy.usecases.rental.tenant.application.type.ExternalContractType;

/**
 * 사용자 API의 tenant 수정 command다. 생략한 필드는 유지하고 기간 중복은 명시적 승인 요청에서만 허용한다.
 */
public record UpdateTenantCommand(
        String name,
        String roomNumber,
        String phone,
        Long rentPrice,
        Long maintenanceFee,
        Long depositAmount,
        Integer paymentDay,
        LocalDate startDate,
        LocalDate endDate,
        boolean clearEndDate,
        Boolean notifyEnabled,
        Long propertyId,
        ExternalContractType contractType,
        Boolean parkingEnabled,
        String vehicleNumber,
        Boolean clearVehicleNumber,
        /** 사용자가 계약 기간 중복 안내를 확인하고 등록·수정을 허용했는지다. 생략하면 false다. */
        boolean allowContractOverlap) {
    /** 기간 중복 승인을 생략한 기존 호출은 중복을 거절한다. */
    public UpdateTenantCommand(
            String name,
            String roomNumber,
            String phone,
            Long rentPrice,
            Long maintenanceFee,
            Long depositAmount,
            Integer paymentDay,
            LocalDate startDate,
            LocalDate endDate,
            boolean clearEndDate,
            Boolean notifyEnabled,
            Long propertyId,
            ExternalContractType contractType,
            Boolean parkingEnabled,
            String vehicleNumber,
            Boolean clearVehicleNumber) {
        this(
                name,
                roomNumber,
                phone,
                rentPrice,
                maintenanceFee,
                depositAmount,
                paymentDay,
                startDate,
                endDate,
                clearEndDate,
                notifyEnabled,
                propertyId,
                contractType,
                parkingEnabled,
                vehicleNumber,
                clearVehicleNumber,
                false);
    }
}
