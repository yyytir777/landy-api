package com.landy.admin.application.dto;

import java.time.LocalDate;

import com.landy.admin.domain.type.AdminContractType;

/**
 * 관리자 임차인 수정 입력이다. null인 필드는 유지한다.
 *
 * <p>관리자 수정은 건물 이동·종료일 삭제·임대인 알림 설정 변경을 받지 않으므로 그 필드를 두지 않는다. 납부일 알림톡 수신 설정은
 * 계약 수정과 별도로 전달한다.
 */
public record AdminUpdateTenantCommand(
        String name,
        String roomNumber,
        String phone,
        Long rentPrice,
        Long maintenanceFee,
        Long depositAmount,
        Integer paymentDay,
        LocalDate startDate,
        LocalDate endDate,
        AdminContractType contractType,
        Boolean parkingEnabled,
        String vehicleNumber,
        Boolean clearVehicleNumber,
        /** 사용자가 계약 기간 중복 안내를 확인하고 등록·수정을 허용했는지다. 생략하면 false다. */
        boolean allowContractOverlap) {
    /** 기간 중복 승인을 생략한 기존 호출은 중복을 거절한다. */
    public AdminUpdateTenantCommand(
            String name,
            String roomNumber,
            String phone,
            Long rentPrice,
            Long maintenanceFee,
            Long depositAmount,
            Integer paymentDay,
            LocalDate startDate,
            LocalDate endDate,
            AdminContractType contractType,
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
                contractType,
                parkingEnabled,
                vehicleNumber,
                clearVehicleNumber,
                false);
    }
}
