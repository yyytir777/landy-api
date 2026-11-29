package com.landy.apis.rental.tenant.presentation.dto;

import java.time.LocalDate;

import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;

import org.hibernate.validator.constraints.CodePointLength;

import com.fasterxml.jackson.annotation.JsonIgnore;

import io.swagger.v3.oas.annotations.media.Schema;

import com.landy.usecases.rental.application.dto.RentalInputConstraints;
import com.landy.usecases.rental.tenant.application.dto.UpdateTenantCommand;
import com.landy.usecases.rental.tenant.application.type.ExternalContractType;

public record UpdateTenantRequest(
        @CodePointLength(max = 255) @Schema(maxLength = 255) String name,
        @Pattern(regexp = ".*\\S.*") @Size(max = 255) String roomNumber,

        @Pattern(regexp = RentalInputConstraints.TENANT_PHONE_PATTERN) String phone,

        @PositiveOrZero @Max(RentalInputConstraints.MAX_AMOUNT) Long rentPrice,

        @PositiveOrZero @Max(RentalInputConstraints.MAX_AMOUNT) Long maintenanceFee,

        @PositiveOrZero Long depositAmount,
        @Min(1) @Max(31) Integer paymentDay,
        LocalDate startDate,
        LocalDate endDate,
        Boolean clearEndDate,
        Boolean notifyEnabled,
        Long propertyId,
        ExternalContractType contractType,
        Boolean parkingEnabled,
        @Size(max = 32) @Pattern(regexp = "(?s).*\\S.*") String vehicleNumber,
        Boolean clearVehicleNumber,
        /** 사용자가 계약 기간 중복 안내를 확인하고 등록·수정을 허용했는지다. 생략하면 false다. */
        @Schema(defaultValue = "false") Boolean allowContractOverlap) {
    /** 기간 중복 승인을 생략한 기존 호출은 중복을 거절한다. */
    public UpdateTenantRequest(
            String name,
            String roomNumber,
            String phone,
            Long rentPrice,
            Long maintenanceFee,
            Long depositAmount,
            Integer paymentDay,
            LocalDate startDate,
            LocalDate endDate,
            Boolean clearEndDate,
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

    /** 기존 호출부의 입력/응답 계약을 유지하는 생성자다. */
    public UpdateTenantRequest(
            String name,
            String roomNumber,
            String phone,
            Long rentPrice,
            Long maintenanceFee,
            Long depositAmount,
            Integer paymentDay,
            LocalDate startDate,
            LocalDate endDate,
            Boolean clearEndDate,
            Boolean notifyEnabled,
            Long propertyId) {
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
                null,
                null,
                null,
                null);
    }

    public UpdateTenantRequest(
            String name,
            String roomNumber,
            String phone,
            Long rentPrice,
            Long depositAmount,
            Integer paymentDay,
            LocalDate startDate,
            LocalDate endDate,
            Boolean notifyEnabled,
            Long propertyId) {
        this(
                name,
                roomNumber,
                phone,
                rentPrice,
                null,
                depositAmount,
                paymentDay,
                startDate,
                endDate,
                null,
                notifyEnabled,
                propertyId);
    }

    public UpdateTenantRequest(
            String name,
            String roomNumber,
            String phone,
            Long rentPrice,
            Long depositAmount,
            Integer paymentDay,
            LocalDate startDate,
            LocalDate endDate,
            Boolean clearEndDate,
            Boolean notifyEnabled,
            Long propertyId) {
        this(
                name,
                roomNumber,
                phone,
                rentPrice,
                null,
                depositAmount,
                paymentDay,
                startDate,
                endDate,
                clearEndDate,
                notifyEnabled,
                propertyId);
    }

    @JsonIgnore
    @AssertTrue(message = "endDate와 clearEndDate는 동시에 지정할 수 없습니다.") public boolean isEndDateUpdateValid() {
        return !Boolean.TRUE.equals(clearEndDate) || endDate == null;
    }

    public UpdateTenantCommand toCommand() {
        return new UpdateTenantCommand(
                name,
                roomNumber,
                phone,
                rentPrice,
                maintenanceFee,
                depositAmount,
                paymentDay,
                startDate,
                endDate,
                Boolean.TRUE.equals(clearEndDate),
                notifyEnabled,
                propertyId,
                contractType,
                parkingEnabled,
                vehicleNumber,
                clearVehicleNumber,
                Boolean.TRUE.equals(allowContractOverlap));
    }
}
