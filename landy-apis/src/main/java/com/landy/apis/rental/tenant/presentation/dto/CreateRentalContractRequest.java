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
import com.landy.usecases.rental.tenant.application.type.ExternalBillingCycle;
import com.landy.usecases.rental.tenant.application.type.ExternalBillingTiming;
import com.landy.usecases.rental.tenant.application.type.ExternalContractType;

public record CreateRentalContractRequest(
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
         * MONTHLY는 매월 임대료, ONE_TIME은 계약 종료일까지의 총액을 시작월에 한 번 청구한다.
         * 등록 시 반드시 명시하며 이후 주기는 변경하지 않는다.
         */
        @NotNull ExternalBillingCycle rentChargeFrequency,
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
        JsonNode rentBillingCycle) {
    public CreateRentalContractRequest {
        contractType = contractType != null ? contractType : ExternalContractType.ROOM;
        billingTiming = billingTiming != null ? billingTiming : ExternalBillingTiming.PREPAID;
    }

    @JsonIgnore
    @AssertTrue(message = "신규 계약은 rentChargeFrequency만 입력해야 합니다.") public boolean isLegacyFrequencyAbsent() {
        return rentBillingCycle == null;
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
                rentChargeFrequency,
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
