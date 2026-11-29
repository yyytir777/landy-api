package com.landy.admin.presentation.dto;

import java.time.LocalDate;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;

import com.landy.contractocr.application.dto.ContractOcrDraftValues;
import com.landy.contractocr.domain.type.ContractOcrBillingCycle;
import com.landy.contractocr.domain.type.ContractOcrBillingTiming;
import com.landy.contractocr.domain.type.ContractOcrContractType;

/** 계약서 공유 HTTP 값이며 보관 artifact DTO와 분리한다. */
public record AdminContractDraftValuesRequest(
        @Size(min = 1, max = 100) String name,
        @Size(min = 1, max = 255) String roomNumber,
        @Size(min = 1, max = 20) String phone,
        @PositiveOrZero @Max(100_000_000_000L) Long rentPrice,
        @PositiveOrZero @Max(100_000_000_000L) Long maintenanceFee,
        @PositiveOrZero @Max(100_000_000_000L) Long depositAmount,
        @Min(1) @Max(31) Integer paymentDay,
        ContractOcrBillingTiming billingTiming,
        LocalDate startDate,
        LocalDate endDate,
        ContractOcrContractType contractType,
        Boolean parkingEnabled,
        @Size(max = 32) @Pattern(regexp = "(?s).*\\S.*") String vehicleNumber,
        ContractOcrBillingCycle rentChargeFrequency) {

    /** 저장 artifact의 청구 빈도를 관리자 HTTP의 정규 필드에 매핑한다. */
    public static AdminContractDraftValuesRequest from(ContractOcrDraftValues values) {
        if (values == null) return null;
        return new AdminContractDraftValuesRequest(
                values.name(),
                values.roomNumber(),
                values.phone(),
                values.rentPrice(),
                values.maintenanceFee(),
                values.depositAmount(),
                values.paymentDay(),
                values.billingTiming(),
                values.startDate(),
                values.endDate(),
                values.contractType(),
                values.parkingEnabled(),
                values.vehicleNumber(),
                values.rentBillingCycle());
    }
    /** 누락을 유지해 저장 artifact 상속을 보존하며 실제 등록 검증은 업무 경계에서 수행한다. */
    public ContractOcrDraftValues toValues() {
        return new ContractOcrDraftValues(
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
                vehicleNumber);
    }
}
