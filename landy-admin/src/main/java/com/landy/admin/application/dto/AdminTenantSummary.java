package com.landy.admin.application.dto;

import java.time.LocalDate;

import com.landy.admin.application.readmodel.AdminTenantSearchRow;
import com.landy.admin.domain.entity.AdminTenant;
import com.landy.admin.domain.type.AdminBillingTiming;
import com.landy.admin.domain.type.AdminContractType;
import com.landy.admin.domain.type.AdminRentChargeFrequency;

public record AdminTenantSummary(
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
         * 기존 어드민 목록 DTO에 추가된 청구 시점이다. PREPAID는 귀속월 당월, POSTPAID는 귀속월
         * 다음 달에 paymentDay를 월말 보정해 dueDate를 계산한다.
         */
        AdminBillingTiming billingTiming,
        /** 기존 어드민 목록 DTO에 추가된 임대료 청구 주기다. ONE_TIME이면 rentPrice는 계약 기간 전체 총액이다. */
        AdminRentChargeFrequency rentChargeFrequency,
        LocalDate startDate,
        LocalDate endDate,
        Boolean notifyEnabled,
        AdminContractType contractType,
        Boolean parkingEnabled,
        String vehicleNumber,
        Boolean dueAlimtalkEnabled,
        String propertyName,
        String userEmail) {
    /** 기존 전체 생성자 계약을 유지하며 추가 식별정보는 검색 projection에서만 채운다. */
    public AdminTenantSummary(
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
                contractType,
                parkingEnabled,
                vehicleNumber,
                dueAlimtalkEnabled,
                null,
                null);
    }

    /** 기존 호출부의 입력/응답 계약을 유지하는 생성자다. */
    public AdminTenantSummary(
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
            Boolean notifyEnabled) {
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
                AdminContractType.ROOM,
                false,
                null,
                false);
    }

    public static AdminTenantSummary from(AdminTenant tenant, String roomName) {
        return new AdminTenantSummary(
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
                tenant.getContractType(),
                tenant.getParkingEnabled(),
                tenant.getVehicleNumber(),
                tenant.isDueAlimtalkEnabled());
    }
    /** 검색된 행과 관계 식별정보를 원문 식별정보로 표시한다. */
    public static AdminTenantSummary fromSearch(AdminTenantSearchRow row) {
        var t = row.tenant();
        return new AdminTenantSummary(
                t.tenantId(),
                t.userId(),
                t.propertyId(),
                t.name(),
                row.roomNumber(),
                t.phone(),
                t.rentPrice(),
                t.maintenanceFee(),
                t.depositAmount(),
                t.paymentDay(),
                t.billingTiming(),
                t.rentChargeFrequency(),
                t.startDate(),
                t.endDate(),
                t.notifyEnabled(),
                t.contractType(),
                t.parkingEnabled(),
                t.vehicleNumber(),
                row.dueAlimtalkEnabled(),
                row.propertyName(),
                row.userEmail());
    }
}
