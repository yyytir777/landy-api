package com.landy.admin.presentation.dto;

import java.time.LocalDate;

import jakarta.validation.Valid;
import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;

import com.fasterxml.jackson.annotation.JsonIgnore;

import com.landy.admin.application.dto.AdminContractPropertySelection;
import com.landy.admin.application.dto.AdminRegisterContractDocumentCommand;
import com.landy.admin.domain.vo.AdminMoney;
import com.landy.admin.domain.vo.AdminTenantContactPhone;
import com.landy.contractocr.application.dto.ContractOcrDraftValues;
import com.landy.contractocr.domain.type.ContractOcrBillingCycle;
import com.landy.contractocr.domain.type.ContractOcrBillingTiming;
import com.landy.contractocr.domain.type.ContractOcrContractType;

/** 검수한 임차인 값과 선택 건물 입력이다. 소유자는 제출 문서에서 결정한다. */
public record AdminRegisterContractDocumentRequest(
        @NotBlank @Size(max = 100) String name,
        @Size(max = 255) String roomNumber,

        @NotBlank @Pattern(regexp = AdminTenantContactPhone.REGEX) String phone,

        @NotNull @PositiveOrZero @Max(AdminMoney.MAX_WON) Long rentPrice,
        @PositiveOrZero @Max(AdminMoney.MAX_WON) Long maintenanceFee,
        @NotNull @PositiveOrZero @Max(AdminMoney.MAX_WON) Long depositAmount,
        @NotNull @Min(1) @Max(31) Integer paymentDay,
        ContractOcrBillingTiming billingTiming,
        @NotNull ContractOcrBillingCycle rentChargeFrequency,
        @NotNull LocalDate startDate,
        LocalDate endDate,
        ContractOcrContractType contractType,
        Boolean parkingEnabled,
        @Size(max = 32) @Pattern(regexp = "(?s).*\\S.*") String vehicleNumber,
        @Positive Long propertyId,
        @Valid AdminContractPropertyRequest propertyUpdate,
        @Valid AdminContractPropertyRequest newProperty,
        /** 사용자가 계약 기간 중복 안내를 확인하고 등록·수정을 허용했는지다. 생략하면 false다. */
        Boolean allowContractOverlap) {
    public AdminRegisterContractDocumentRequest {
        contractType = contractType == null ? ContractOcrContractType.ROOM : contractType;
        billingTiming = billingTiming == null ? ContractOcrBillingTiming.PREPAID : billingTiming;
    }

    public AdminRegisterContractDocumentCommand toCommand() {
        return new AdminRegisterContractDocumentCommand(
                new ContractOcrDraftValues(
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
                        contractType,
                        parkingEnabled,
                        vehicleNumber),
                new AdminContractPropertySelection(
                        propertyId,
                        propertyUpdate == null ? null : propertyUpdate.toValues(),
                        newProperty == null ? null : newProperty.toValues()),
                Boolean.TRUE.equals(allowContractOverlap));
    }

    @JsonIgnore
    @AssertTrue(message = "새 건물과 기존 건물 선택·수정은 함께 보낼 수 없습니다.") public boolean isPropertyInputValid() {
        return newProperty == null || propertyId == null && propertyUpdate == null;
    }

    @JsonIgnore
    @AssertTrue(message = "주차는 호실을 입력하지 않으며, 그 외 유형은 호실 또는 공간명이 필요합니다.") public boolean isRoomInputValid() {
        return contractType == ContractOcrContractType.PARKING
                ? roomNumber == null
                : roomNumber != null && !roomNumber.isBlank();
    }

    @JsonIgnore
    @AssertTrue(message = "차량번호는 주차 이용 시에만 입력할 수 있으며 월주차는 주차 이용을 해제할 수 없습니다.") public boolean isParkingInputValid() {
        boolean enabled = contractType == ContractOcrContractType.PARKING
                ? !Boolean.FALSE.equals(parkingEnabled)
                : Boolean.TRUE.equals(parkingEnabled);
        return (contractType != ContractOcrContractType.PARKING || enabled) && (vehicleNumber == null || enabled);
    }
}
