package com.landy.admin.presentation.dto;

import java.time.LocalDate;

import com.landy.admin.application.dto.AdminTenantSummary;
import com.landy.admin.domain.type.AdminBillingTiming;
import com.landy.admin.domain.type.AdminContractType;
import com.landy.admin.domain.type.AdminRentChargeFrequency;

/** 관리자 HTTP의 기존 어휘와 정규 청구 필드를 함께 제공한다. */
public record AdminTenantSummaryHttpResponse(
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
        LocalDate startDate,
        LocalDate endDate,
        Boolean notifyEnabled,
        AdminContractType contractType,
        Boolean parkingEnabled,
        String vehicleNumber,
        Boolean dueAlimtalkEnabled,
        String propertyName,
        String userEmail,
        AdminRentChargeFrequency rentChargeFrequency) {

    public static AdminTenantSummaryHttpResponse from(AdminTenantSummary value) {
        return new AdminTenantSummaryHttpResponse(
                value.tenantId(),
                value.userId(),
                value.propertyId(),
                value.name(),
                value.roomNumber(),
                value.phone(),
                value.rentPrice(),
                value.maintenanceFee(),
                value.depositAmount(),
                value.paymentDay(),
                value.billingTiming(),
                value.startDate(),
                value.endDate(),
                value.notifyEnabled(),
                value.contractType(),
                value.parkingEnabled(),
                value.vehicleNumber(),
                value.dueAlimtalkEnabled(),
                value.propertyName(),
                value.userEmail(),
                value.rentChargeFrequency());
    }
}
