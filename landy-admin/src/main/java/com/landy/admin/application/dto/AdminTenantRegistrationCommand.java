package com.landy.admin.application.dto;

import java.time.LocalDate;

import com.landy.admin.domain.type.AdminBillingTiming;
import com.landy.admin.domain.type.AdminContractType;
import com.landy.admin.domain.type.AdminRentChargeFrequency;

/**
 * 관리자가 계약서 검수 결과로 임차인을 등록할 때의 입력이다. 사용자 앱의 임차인 등록과 같은 필드·생략 의미를 가진다.
 *
 * <p>계약 유형을 생략하면 ROOM이다. 청구 시점은 호출자가 확정해 넘긴다. 건물을 생략하면 임대인의 가장 오래된 활성 건물에 등록하고,
 * 알림 설정은 생략하면 등록 기본값(임대인 알림 켜짐, 납부일 알림톡 꺼짐)을 쓴다.
 */
public record AdminTenantRegistrationCommand(
        String name,
        String roomNumber,
        String phone,
        /** 회차당 임대료다. 월 주기면 월세, 일시납이면 계약 기간 전체 총액이다. */
        Long rentPrice,
        Long maintenanceFee,
        Long depositAmount,
        Integer paymentDay,
        AdminBillingTiming billingTiming,
        /** 임대료 청구 주기다. ONE_TIME은 PREPAID만 허용한다. */
        AdminRentChargeFrequency rentChargeFrequency,
        LocalDate startDate,
        LocalDate endDate,
        Boolean notifyEnabled,
        Long propertyId,
        AdminContractType contractType,
        Boolean parkingEnabled,
        String vehicleNumber,
        Boolean dueAlimtalkEnabled,
        /** 사용자가 계약 기간 중복 안내를 확인하고 등록·수정을 허용했는지다. 생략하면 false다. */
        boolean allowContractOverlap) {
    /** 기간 중복 승인을 생략한 기존 호출은 중복을 거절한다. */
    public AdminTenantRegistrationCommand(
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
            Long propertyId,
            AdminContractType contractType,
            Boolean parkingEnabled,
            String vehicleNumber,
            Boolean dueAlimtalkEnabled) {
        this(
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
                propertyId,
                contractType,
                parkingEnabled,
                vehicleNumber,
                dueAlimtalkEnabled,
                false);
    }

    public AdminTenantRegistrationCommand {
        contractType = contractType != null ? contractType : AdminContractType.ROOM;
    }
}
