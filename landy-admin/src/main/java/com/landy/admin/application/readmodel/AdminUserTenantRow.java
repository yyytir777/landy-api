package com.landy.admin.application.readmodel;

import java.time.LocalDate;

import com.landy.admin.domain.type.AdminBillingTiming;
import com.landy.admin.domain.type.AdminContractType;
import com.landy.admin.domain.type.AdminRentChargeFrequency;

/** 사용자 상세의 임차인 목록이 tenants에서 읽는 행이다. 호실 표시명은 roomId로 따로 해석한다. */
public record AdminUserTenantRow(
        Long tenantId,
        Long userId,
        Long propertyId,
        Long roomId,
        String name,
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
        String vehicleNumber) {}
