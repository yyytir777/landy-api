package com.landy.admin.presentation.dto;

import java.time.LocalDate;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;

import org.hibernate.validator.constraints.CodePointLength;

import io.swagger.v3.oas.annotations.media.Schema;

import com.landy.admin.application.dto.AdminUpdateTenantCommand;
import com.landy.admin.domain.type.AdminContractType;
import com.landy.admin.domain.vo.AdminMoney;
import com.landy.admin.domain.vo.AdminTenantContactPhone;

public record AdminUpdateTenantRequest(
        @CodePointLength(max = 255) @Schema(maxLength = 255) String name,
        @Pattern(regexp = ".*\\S.*") @Size(max = 255) String roomNumber,
        @Pattern(regexp = AdminTenantContactPhone.REGEX) String phone,
        @PositiveOrZero @Max(AdminMoney.MAX_WON) Long rentPrice,
        @PositiveOrZero @Max(AdminMoney.MAX_WON) Long maintenanceFee,
        @PositiveOrZero Long depositAmount,
        @Min(1) @Max(31) Integer paymentDay,
        LocalDate startDate,
        LocalDate endDate,
        AdminContractType contractType,
        Boolean parkingEnabled,
        @Size(max = 32) @Pattern(regexp = "(?s).*\\S.*") String vehicleNumber,
        Boolean clearVehicleNumber,
        /** 세입자에게 가는 납부일 알림톡 수신 설정이다. 생략하면 유지한다. 계약 수정 command와 별도로 전달한다. */
        Boolean dueAlimtalkEnabled,
        /** 사용자가 계약 기간 중복 안내를 확인하고 등록·수정을 허용했는지다. 생략하면 false다. */
        @Schema(defaultValue = "false") Boolean allowContractOverlap) {
    /** 기간 중복 승인을 생략한 기존 호출은 중복을 거절한다. */
    public AdminUpdateTenantRequest(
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
            Boolean dueAlimtalkEnabled) {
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
                dueAlimtalkEnabled,
                false);
    }

    /** 계약 필드만 관리자 수정 command로 바꾼다. 종료일 삭제·알림 설정·건물 이동은 관리자 수정에서 받지 않는다. */
    public AdminUpdateTenantCommand toCommand() {
        return new AdminUpdateTenantCommand(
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
                Boolean.TRUE.equals(allowContractOverlap));
    }
}
