package com.landy.admin.presentation.dto;

import java.time.LocalDate;

import com.fasterxml.jackson.annotation.JsonInclude;

import com.landy.contractocr.application.dto.ContractOcrDraftValues;
import com.landy.contractocr.domain.type.ContractOcrBillingCycle;
import com.landy.contractocr.domain.type.ContractOcrBillingTiming;
import com.landy.contractocr.domain.type.ContractOcrContractType;

/** 계약서 공유 HTTP 값이며 보관 artifact DTO와 분리한다. */
@JsonInclude(JsonInclude.Include.ALWAYS)
public record AdminContractDraftValuesResponse(
        String name,
        String roomNumber,
        String phone,
        Long rentPrice,
        Long maintenanceFee,
        Long depositAmount,
        Integer paymentDay,
        ContractOcrBillingTiming billingTiming,
        LocalDate startDate,
        LocalDate endDate,
        @JsonInclude(JsonInclude.Include.NON_NULL) ContractOcrContractType contractType,
        @JsonInclude(JsonInclude.Include.NON_NULL) Boolean parkingEnabled,
        @JsonInclude(JsonInclude.Include.NON_NULL) String vehicleNumber,
        ContractOcrBillingCycle rentChargeFrequency) {

    /** 저장 artifact의 청구 빈도를 관리자 HTTP의 정규 필드에 매핑한다. */
    public static AdminContractDraftValuesResponse from(ContractOcrDraftValues values) {
        if (values == null) return null;
        return new AdminContractDraftValuesResponse(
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
}
