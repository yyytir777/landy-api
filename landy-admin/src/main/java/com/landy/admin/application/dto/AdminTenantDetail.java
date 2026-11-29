package com.landy.admin.application.dto;

import java.time.LocalDate;
import java.time.LocalDateTime;

import com.landy.admin.domain.entity.AdminTenant;
import com.landy.admin.domain.type.AdminBillingTiming;
import com.landy.admin.domain.type.AdminContractType;
import com.landy.admin.domain.type.AdminRentChargeFrequency;

public record AdminTenantDetail(
        Long tenantId,
        Long userId,
        Long propertyId,
        String name,
        String roomNumber,
        String phone,
        Long rentPrice,
        Long maintenanceFee,
        Long depositAmount,
        Integer paymentDay,
        /**
         * 기존 어드민 상세 DTO에 추가된 청구 시점이다. PREPAID는 귀속월 당월, POSTPAID는 귀속월
         * 다음 달에 paymentDay를 월말 보정해 dueDate를 계산한다.
         */
        AdminBillingTiming billingTiming,
        /** 기존 어드민 상세 DTO에 추가된 임대료 청구 주기다. ONE_TIME이면 rentPrice는 계약 기간 전체 총액이다. */
        AdminRentChargeFrequency rentChargeFrequency,
        LocalDate startDate,
        LocalDate endDate,
        Boolean notifyEnabled,
        LocalDateTime createdAt,
        LocalDateTime updatedAt,
        AdminContractType contractType,
        Boolean parkingEnabled,
        String vehicleNumber,
        Boolean dueAlimtalkEnabled,
        String propertyName,
        String propertyAddress,
        String userEmail,
        String userPhone) {

    /** 기존 상세 생성자는 관계 식별정보 없이도 호환된다. */
    public AdminTenantDetail(
            Long tenantId,
            Long userId,
            Long propertyId,
            String name,
            String roomNumber,
            String phone,
            Long rentPrice,
            Long maintenanceFee,
            Long depositAmount,
            Integer paymentDay,
            AdminBillingTiming billingTiming,
            AdminRentChargeFrequency rentChargeFrequency,
            LocalDate startDate,
            LocalDate endDate,
            Boolean notifyEnabled,
            LocalDateTime createdAt,
            LocalDateTime updatedAt,
            AdminContractType contractType,
            Boolean parkingEnabled,
            String vehicleNumber,
            Boolean dueAlimtalkEnabled) {
        this(
                tenantId,
                userId,
                propertyId,
                name,
                roomNumber,
                phone,
                rentPrice,
                maintenanceFee,
                depositAmount,
                paymentDay,
                billingTiming,
                rentChargeFrequency,
                startDate,
                endDate,
                notifyEnabled,
                createdAt,
                updatedAt,
                contractType,
                parkingEnabled,
                vehicleNumber,
                dueAlimtalkEnabled,
                null,
                null,
                null,
                null);
    }

    /** 기존 호출부의 입력/응답 계약을 유지하는 생성자다. */
    public AdminTenantDetail(
            Long tenantId,
            Long userId,
            Long propertyId,
            String name,
            String roomNumber,
            String phone,
            Long rentPrice,
            Long maintenanceFee,
            Long depositAmount,
            Integer paymentDay,
            AdminBillingTiming billingTiming,
            AdminRentChargeFrequency rentChargeFrequency,
            LocalDate startDate,
            LocalDate endDate,
            Boolean notifyEnabled,
            LocalDateTime createdAt,
            LocalDateTime updatedAt) {
        this(
                tenantId,
                userId,
                propertyId,
                name,
                roomNumber,
                phone,
                rentPrice,
                maintenanceFee,
                depositAmount,
                paymentDay,
                billingTiming,
                rentChargeFrequency,
                startDate,
                endDate,
                notifyEnabled,
                createdAt,
                updatedAt,
                AdminContractType.ROOM,
                false,
                null,
                false);
    }

    public static AdminTenantDetail from(AdminTenant tenant, String roomName) {
        return from(tenant, roomName, null, null, null, null);
    }

    public static AdminTenantDetail from(
            AdminTenant tenant,
            String roomName,
            String propertyName,
            String propertyAddress,
            String userEmail,
            String userPhone) {
        return new AdminTenantDetail(
                tenant.getTenantId(),
                tenant.getUserId(),
                tenant.getPropertyId(),
                tenant.getName(),
                roomName,
                tenant.getPhone(),
                tenant.getRentPrice(),
                tenant.getMaintenanceFee(),
                tenant.getDepositAmount(),
                tenant.getPaymentDay(),
                tenant.getBillingTiming(),
                tenant.getRentChargeFrequency(),
                tenant.getStartDate(),
                tenant.getEndDate(),
                tenant.getNotifyEnabled(),
                tenant.getCreatedAt(),
                tenant.getUpdatedAt(),
                tenant.getContractType(),
                tenant.getParkingEnabled(),
                tenant.getVehicleNumber(),
                tenant.isDueAlimtalkEnabled(),
                propertyName,
                propertyAddress,
                userEmail,
                userPhone);
    }
}
