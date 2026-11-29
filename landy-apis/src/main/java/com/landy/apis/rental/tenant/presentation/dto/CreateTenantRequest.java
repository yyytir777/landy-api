package com.landy.apis.rental.tenant.presentation.dto;

import java.time.LocalDate;

import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;

import org.hibernate.validator.constraints.CodePointLength;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonProperty;

import io.swagger.v3.oas.annotations.media.Schema;
import tools.jackson.databind.JsonNode;

import com.landy.usecases.rental.application.dto.RentalInputConstraints;
import com.landy.usecases.rental.tenant.application.dto.CreateTenantCommand;
import com.landy.usecases.rental.tenant.application.type.ExternalBillingTiming;
import com.landy.usecases.rental.tenant.application.type.ExternalContractType;

/** @deprecated {@link CreateRentalContractRequest}를 사용한다. */
@Deprecated(forRemoval = true)
@Schema(deprecated = true)
public record CreateTenantRequest(
        @NotBlank @CodePointLength(max = 255) @Schema(maxLength = 255)
        String name,

        @Size(max = 255) String roomNumber,

        @NotBlank @Pattern(regexp = RentalInputConstraints.TENANT_PHONE_PATTERN) String phone,

        @NotNull @PositiveOrZero @Max(RentalInputConstraints.MAX_AMOUNT) Long rentPrice,

        @PositiveOrZero @Max(RentalInputConstraints.MAX_AMOUNT) Long maintenanceFee,

        @NotNull @PositiveOrZero Long depositAmount,
        @NotNull @Min(1) @Max(31) Integer paymentDay,
        /**
         * 기존 DTO에 추가된 청구 시점이다. PREPAID는 귀속월 당월, POSTPAID는 귀속월 다음 달에
         * paymentDay를 월말 보정해 dueDate를 계산한다. 생략하면 기존 동작인 PREPAID다.
         */
        ExternalBillingTiming billingTiming,
        /**
         * 기존 앱의 YEARLY를 계약 전체 일시납으로 변환하는 HTTP 호환 값이다.
         * 생략하면 기존처럼 MONTHLY이며, 매년 반복되는 청구는 생성하지 않는다.
         */
        LegacyRentBillingCycle rentBillingCycle,
        @NotNull LocalDate startDate,
        LocalDate endDate,
        Boolean notifyEnabled,
        Long propertyId,
        ExternalContractType contractType,
        Boolean parkingEnabled,
        @Size(max = 32) @Pattern(regexp = "(?s).*\\S.*") String vehicleNumber,
        /** 등록과 동시에 세입자 납부일 알림톡을 켠다. 생략하면 꺼짐이다. */
        Boolean dueAlimtalkEnabled,
        /** 사용자가 계약 기간 중복 안내를 확인하고 등록·수정을 허용했는지다. 생략하면 false다. */
        @Schema(defaultValue = "false") Boolean allowContractOverlap,

        @Schema(hidden = true) @JsonProperty(access = JsonProperty.Access.WRITE_ONLY)
        JsonNode rentChargeFrequency) {
    /** 기존 Java 호출부와 JSON 기본값을 유지하며 canonical 전용 필드는 받지 않는다. */
    public CreateTenantRequest(
            String name,
            String roomNumber,
            String phone,
            Long rentPrice,
            Long maintenanceFee,
            Long depositAmount,
            Integer paymentDay,
            ExternalBillingTiming billingTiming,
            LegacyRentBillingCycle rentBillingCycle,
            LocalDate startDate,
            LocalDate endDate,
            Boolean notifyEnabled,
            Long propertyId,
            ExternalContractType contractType,
            Boolean parkingEnabled,
            String vehicleNumber,
            Boolean dueAlimtalkEnabled,
            Boolean allowContractOverlap) {
        this(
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
                propertyId,
                contractType,
                parkingEnabled,
                vehicleNumber,
                dueAlimtalkEnabled,
                allowContractOverlap,
                null);
    }

    @JsonIgnore
    @AssertTrue(message = "기존 계약 API는 rentBillingCycle만 입력해야 합니다.") public boolean isCanonicalFrequencyAbsent() {
        return rentChargeFrequency == null;
    }

    /** 기간 중복 승인을 생략한 기존 호출은 중복을 거절한다. */
    public CreateTenantRequest(
            String name,
            String roomNumber,
            String phone,
            Long rentPrice,
            Long maintenanceFee,
            Long depositAmount,
            Integer paymentDay,
            ExternalBillingTiming billingTiming,
            LegacyRentBillingCycle rentBillingCycle,
            LocalDate startDate,
            LocalDate endDate,
            Boolean notifyEnabled,
            Long propertyId,
            ExternalContractType contractType,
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
                rentBillingCycle,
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

    /** 기존 호출부의 입력/응답 계약을 유지하는 생성자다. */
    public CreateTenantRequest(
            String name,
            String roomNumber,
            String phone,
            Long rentPrice,
            Long maintenanceFee,
            Long depositAmount,
            Integer paymentDay,
            ExternalBillingTiming billingTiming,
            LegacyRentBillingCycle rentBillingCycle,
            LocalDate startDate,
            LocalDate endDate,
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
                billingTiming,
                rentBillingCycle,
                startDate,
                endDate,
                notifyEnabled,
                propertyId,
                ExternalContractType.ROOM,
                null,
                null,
                null);
    }

    public CreateTenantRequest {
        contractType = contractType != null ? contractType : ExternalContractType.ROOM;
        billingTiming = billingTiming != null ? billingTiming : ExternalBillingTiming.PREPAID;
        rentBillingCycle = rentBillingCycle != null ? rentBillingCycle : LegacyRentBillingCycle.MONTHLY;
    }

    public CreateTenantRequest(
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
                ExternalBillingTiming.PREPAID,
                LegacyRentBillingCycle.MONTHLY,
                startDate,
                endDate,
                notifyEnabled,
                propertyId);
    }

    @JsonIgnore
    @AssertTrue(message = "주차는 호실을 입력하지 않으며, 그 외 유형은 호실 또는 공간명이 필요합니다.") public boolean isRoomInputValid() {
        return contractType == ExternalContractType.PARKING
                ? roomNumber == null
                : roomNumber != null && !roomNumber.isBlank();
    }

    @JsonIgnore
    @AssertTrue(message = "차량번호는 주차 이용 시에만 입력할 수 있으며 월주차는 주차 이용을 해제할 수 없습니다.") public boolean isParkingInputValid() {
        boolean enabled = contractType == ExternalContractType.PARKING
                ? !Boolean.FALSE.equals(parkingEnabled)
                : Boolean.TRUE.equals(parkingEnabled);
        return (contractType != ExternalContractType.PARKING || enabled) && (vehicleNumber == null || enabled);
    }

    public CreateTenantCommand toCommand() {
        return new CreateTenantCommand(
                name,
                roomNumber,
                phone,
                rentPrice,
                maintenanceFee,
                depositAmount,
                paymentDay,
                billingTiming,
                rentBillingCycle.toCanonical(),
                startDate,
                endDate,
                notifyEnabled,
                propertyId,
                contractType,
                parkingEnabled,
                vehicleNumber,
                dueAlimtalkEnabled,
                Boolean.TRUE.equals(allowContractOverlap));
    }
}
